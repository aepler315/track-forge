// Scan-time tag reader (§5 R5-11 "tag extraction (TagLib, native, fd-based)", §15 R15-24/25).
//
// libtrackforge_tags.so: JNI over TagLib 2 (libtag.so, dynamically linked — §2 LGPL). Returns a
// flat String[] of key/value pairs so the Kotlin side owns all string parsing (RG/R128, rating
// scales, n/N numbers, dates) where it is unit-tested on the JVM:
//   - PropertyMap entries: KEY (upper-cased) → one pair per value, in tag order (multi-values).
//   - "@…" synthetic keys: technical properties, POPM rating, picture presence, tag types, and
//     the FLAC CUESHEET block as "@CUE_BLOCK_TRACK" = "<number>:<startMs>" pairs.
#include <jni.h>
#include <android/log.h>
#include <sys/stat.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>
#include <string>
#include <utility>
#include <vector>

#include "tag_logic.h"

#include <taglib/aifffile.h>
#include <taglib/aiffproperties.h>
#include <taglib/apefile.h>
#include <taglib/apeproperties.h>
#include <taglib/apetag.h>
#include <taglib/dsdifffile.h>
#include <taglib/dsdiffproperties.h>
#include <taglib/dsffile.h>
#include <taglib/dsfproperties.h>
#include <taglib/fileref.h>
#include <taglib/flacfile.h>
#include <taglib/flacproperties.h>
#include <taglib/id3v1tag.h>
#include <taglib/id3v2tag.h>
#include <taglib/mp4file.h>
#include <taglib/mp4properties.h>
#include <taglib/mpcfile.h>
#include <taglib/mpegfile.h>
#include <taglib/oggflacfile.h>
#include <taglib/opusfile.h>
#include <taglib/popularimeterframe.h>
#include <taglib/tiostream.h>
#include <taglib/tpropertymap.h>
#include <taglib/vorbisfile.h>
#include <taglib/wavfile.h>
#include <taglib/wavpackfile.h>
#include <taglib/wavpackproperties.h>
#include <taglib/wavproperties.h>
#include <taglib/xiphcomment.h>

#define TF_TAG_LOG(...) __android_log_print(ANDROID_LOG_WARN, "TrackForgeTags", __VA_ARGS__)

namespace {

using namespace trackforge::tags;

/**
 * Read-only TagLib stream over a borrowed fd. pread() only — the caller's file offset is never
 * moved and the fd is never closed here (Kotlin owns the ParcelFileDescriptor). name() carries
 * the display name so FileRef can pick the format by extension, then fall back to content.
 */
class FdStream final : public TagLib::IOStream {
public:
    FdStream(int fd, std::string name) : fd_(fd), name_(std::move(name)) {
        // fstat, not lseek(SEEK_END): the borrowed fd's offset must stay where the caller left it.
        struct stat st {};
        length_ = (fstat(fd_, &st) == 0 && st.st_size > 0) ? static_cast<TagLib::offset_t>(st.st_size) : 0;
    }

    TagLib::FileName name() const override { return name_.c_str(); }

    TagLib::ByteVector readBlock(size_t length) override {
        if (length == 0 || pos_ >= length_) return {};
        const auto want = static_cast<size_t>(std::min<TagLib::offset_t>(length, length_ - pos_));
        TagLib::ByteVector out(static_cast<unsigned int>(want), '\0');
        size_t got = 0;
        while (got < want) {
            // pread64: off_t is 32-bit on armeabi-v7a/x86, which would wrap past 2 GiB.
            const ssize_t n = pread64(fd_, out.data() + got, want - got, static_cast<off64_t>(pos_ + got));
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) break;
            got += static_cast<size_t>(n);
        }
        out.resize(static_cast<unsigned int>(got));
        pos_ += got;
        return out;
    }

    void writeBlock(const TagLib::ByteVector&) override {}
    void insert(const TagLib::ByteVector&, TagLib::offset_t, size_t) override {}
    void removeBlock(TagLib::offset_t, size_t) override {}
    bool readOnly() const override { return true; }
    bool isOpen() const override { return fd_ >= 0; }

    void seek(TagLib::offset_t offset, Position p) override {
        TagLib::offset_t base = 0;
        if (p == Current) base = pos_;
        else if (p == End) base = length_;
        pos_ = std::max<TagLib::offset_t>(0, base + offset);
    }

    TagLib::offset_t tell() const override { return pos_; }
    TagLib::offset_t length() override { return length_; }
    void truncate(TagLib::offset_t) override {}

private:
    int fd_;
    std::string name_;
    TagLib::offset_t pos_ = 0;
    TagLib::offset_t length_ = 0;
};

using Pairs = std::vector<std::pair<std::string, TagLib::String>>;

void add(Pairs& out, const std::string& key, const TagLib::String& value) {
    out.emplace_back(key, value);
}

void add(Pairs& out, const std::string& key, long long value) {
    out.emplace_back(key, TagLib::String(std::to_string(value)));
}

std::string upperKey(const TagLib::String& key) {
    return key.upper().to8Bit(true);
}

/** Merges [lower] into [into] only for keys [into] lacks (§5 R5-27 "lower tags fill empty fields"). */
void fillMissing(TagLib::PropertyMap& into, const TagLib::PropertyMap& lower) {
    for (const auto& [key, values] : lower) {
        if (!into.contains(key) && !values.isEmpty()) into.insert(key, values);
    }
}

/**
 * §5 R5-27 sources per field. TagLib's own File::properties() takes the first non-empty tag
 * only; MP3 and APEv2 containers need per-key fill-in from the lower tags.
 */
TagLib::PropertyMap mergedProperties(TagLib::File* file, std::string& tagTypes) {
    if (auto* mpeg = dynamic_cast<TagLib::MPEG::File*>(file)) {
        TagLib::PropertyMap props;
        if (mpeg->hasID3v2Tag()) { props = mpeg->ID3v2Tag()->properties(); tagTypes += "ID3v2,"; }
        if (mpeg->hasAPETag()) { fillMissing(props, mpeg->APETag()->properties()); tagTypes += "APE,"; }
        // ID3v1 is never used for a field when an ID3v2 tag exists.
        if (mpeg->hasID3v1Tag()) {
            tagTypes += "ID3v1,";
            if (!mpeg->hasID3v2Tag()) fillMissing(props, mpeg->ID3v1Tag()->properties());
        }
        return props;
    }
    auto apeFirst = [&](TagLib::APE::Tag* ape, TagLib::ID3v1::Tag* v1) {
        TagLib::PropertyMap props;
        if (ape) { props = ape->properties(); tagTypes += "APE,"; }
        if (v1) { fillMissing(props, v1->properties()); tagTypes += "ID3v1,"; }
        return props;
    };
    if (auto* wv = dynamic_cast<TagLib::WavPack::File*>(file)) {
        return apeFirst(wv->hasAPETag() ? wv->APETag() : nullptr, wv->hasID3v1Tag() ? wv->ID3v1Tag() : nullptr);
    }
    if (auto* ape = dynamic_cast<TagLib::APE::File*>(file)) {
        return apeFirst(ape->hasAPETag() ? ape->APETag() : nullptr, ape->hasID3v1Tag() ? ape->ID3v1Tag() : nullptr);
    }
    if (auto* mpc = dynamic_cast<TagLib::MPC::File*>(file)) {
        return apeFirst(mpc->hasAPETag() ? mpc->APETag() : nullptr, mpc->hasID3v1Tag() ? mpc->ID3v1Tag() : nullptr);
    }
    if (auto* flac = dynamic_cast<TagLib::FLAC::File*>(file)) {
        // ID3 is ignored when a Vorbis comment block exists.
        if (flac->hasXiphComment()) { tagTypes += "Vorbis,"; return flac->xiphComment()->properties(); }
        if (flac->hasID3v2Tag()) { tagTypes += "ID3v2,"; return flac->ID3v2Tag()->properties(); }
        if (flac->hasID3v1Tag()) { tagTypes += "ID3v1,"; return flac->ID3v1Tag()->properties(); }
        return {};
    }
    if (auto* wav = dynamic_cast<TagLib::RIFF::WAV::File*>(file)) {
        // WAV: ID3 > RIFF INFO.
        TagLib::PropertyMap props;
        if (wav->hasID3v2Tag()) { props = wav->ID3v2Tag()->properties(); tagTypes += "ID3v2,"; }
        if (wav->hasInfoTag()) { fillMissing(props, wav->InfoTag()->properties()); tagTypes += "INFO,"; }
        return props;
    }
    return file->properties();
}

/** The ID3v2 tag that carries POPM frames for this container, if any. */
TagLib::ID3v2::Tag* id3v2Of(TagLib::File* file) {
    if (auto* f = dynamic_cast<TagLib::MPEG::File*>(file)) return f->hasID3v2Tag() ? f->ID3v2Tag() : nullptr;
    if (auto* f = dynamic_cast<TagLib::FLAC::File*>(file)) {
        return (!f->hasXiphComment() && f->hasID3v2Tag()) ? f->ID3v2Tag() : nullptr;
    }
    if (auto* f = dynamic_cast<TagLib::RIFF::WAV::File*>(file)) return f->hasID3v2Tag() ? f->ID3v2Tag() : nullptr;
    if (auto* f = dynamic_cast<TagLib::RIFF::AIFF::File*>(file)) return f->hasID3v2Tag() ? f->tag() : nullptr;
    if (auto* f = dynamic_cast<TagLib::DSF::File*>(file)) return f->tag();
    if (auto* f = dynamic_cast<TagLib::DSDIFF::File*>(file)) return f->hasID3v2Tag() ? f->ID3v2Tag() : nullptr;
    return nullptr;
}

int popmRating(TagLib::File* file) {
    TagLib::ID3v2::Tag* tag = id3v2Of(file);
    if (tag == nullptr) return -1;
    std::vector<PopmFrame> frames;
    for (auto* frame : tag->frameList("POPM")) {
        if (auto* popm = dynamic_cast<TagLib::ID3v2::PopularimeterFrame*>(frame)) {
            frames.push_back({popm->email().to8Bit(true), popm->rating()});
        }
    }
    return selectPopmRating(frames);
}

/** Codec label (§18.4 tech readout) and bits per sample (0 = not applicable / unknown). */
std::pair<const char*, int> codecAndBits(TagLib::File* file) {
    auto* props = file->audioProperties();
    if (auto* f = dynamic_cast<TagLib::FLAC::File*>(file)) return {"FLAC", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (auto* f = dynamic_cast<TagLib::Ogg::FLAC::File*>(file)) return {"FLAC", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (dynamic_cast<TagLib::MPEG::File*>(file)) return {"MP3", 0};
    if (auto* f = dynamic_cast<TagLib::MP4::File*>(file)) {
        auto* p = f->audioProperties();
        if (p != nullptr && p->codec() == TagLib::MP4::Properties::ALAC) return {"ALAC", p->bitsPerSample()};
        return {"AAC", 0};
    }
    if (dynamic_cast<TagLib::Ogg::Opus::File*>(file)) return {"Opus", 0};
    if (dynamic_cast<TagLib::Ogg::Vorbis::File*>(file)) return {"Vorbis", 0};
    if (auto* f = dynamic_cast<TagLib::RIFF::WAV::File*>(file)) return {"WAV", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (auto* f = dynamic_cast<TagLib::RIFF::AIFF::File*>(file)) return {"AIFF", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (auto* f = dynamic_cast<TagLib::WavPack::File*>(file)) return {"WavPack", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (auto* f = dynamic_cast<TagLib::APE::File*>(file)) return {"APE", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 0};
    if (auto* f = dynamic_cast<TagLib::DSF::File*>(file)) return {"DSD", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 1};
    if (auto* f = dynamic_cast<TagLib::DSDIFF::File*>(file)) return {"DSD", f->audioProperties() ? f->audioProperties()->bitsPerSample() : 1};
    if (dynamic_cast<TagLib::MPC::File*>(file)) return {"Musepack", 0};
    (void)props;
    return {nullptr, 0};
}

jstring toJava(JNIEnv* env, const TagLib::String& s) {
    // UTF-16 keeps supplementary characters intact (NewStringUTF wants modified UTF-8).
    const TagLib::ByteVector le = s.data(TagLib::String::UTF16LE);
    const auto units = static_cast<jsize>(le.size() / 2);
    std::vector<jchar> chars(static_cast<size_t>(units));
    for (jsize i = 0; i < units; ++i) {
        chars[static_cast<size_t>(i)] = static_cast<jchar>(
            static_cast<uint8_t>(le[static_cast<unsigned int>(i * 2)]) |
            (static_cast<uint8_t>(le[static_cast<unsigned int>(i * 2 + 1)]) << 8));
    }
    return env->NewString(chars.data(), units);
}

Pairs readAll(int fd, const std::string& name) {
    Pairs out;
    FdStream stream(fd, name);
    if (stream.length() <= 0) return out;
    TagLib::FileRef ref(&stream, true, TagLib::AudioProperties::Average);
    TagLib::File* file = ref.file();
    if (ref.isNull() || file == nullptr || !file->isValid()) return out;

    std::string tagTypes;
    const TagLib::PropertyMap props = mergedProperties(file, tagTypes);
    for (const auto& [key, values] : props) {
        const std::string k = upperKey(key);
        for (const auto& v : values) add(out, k, v);
    }

    const auto [codec, bits] = codecAndBits(file);
    if (codec != nullptr) add(out, "@CODEC", TagLib::String(codec));
    if (bits > 0) add(out, "@BITS_PER_SAMPLE", bits);
    if (auto* ap = file->audioProperties()) {
        if (ap->sampleRate() > 0) add(out, "@SAMPLE_RATE", ap->sampleRate());
        if (ap->channels() > 0) add(out, "@CHANNELS", ap->channels());
        if (ap->lengthInMilliseconds() > 0) add(out, "@DURATION_MS", ap->lengthInMilliseconds());
        if (ap->bitrate() > 0) add(out, "@BITRATE_KBPS", ap->bitrate());
    }
    const int popm = popmRating(file);
    if (popm >= 0) add(out, "@POPM_RATING", popm);
    if (file->complexPropertyKeys().contains("PICTURE")) add(out, "@HAS_PICTURE", 1);
    if (!tagTypes.empty()) add(out, "@TAG_TYPES", TagLib::String(tagTypes.substr(0, tagTypes.size() - 1)));

    // §5 R5-34: the FLAC CUESHEET metadata block (not exposed by TagLib) — native FLAC only.
    if (dynamic_cast<TagLib::FLAC::File*>(file) != nullptr) {
        const FlacCueSheet sheet = parseFlacCueSheet([fd](uint64_t offset, uint8_t* dst, size_t len) {
            size_t got = 0;
            while (got < len) {
                const ssize_t n = pread64(fd, dst + got, len - got, static_cast<off64_t>(offset + got));
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) return false;
                got += static_cast<size_t>(n);
            }
            return true;
        });
        for (const auto& child : cueChildTimings(sheet)) {
            add(out, "@CUE_BLOCK_TRACK", TagLib::String(std::to_string(child.number) + ":" + std::to_string(child.startMs)));
        }
    }
    return out;
}

}  // namespace

extern "C" JNIEXPORT jobjectArray JNICALL
Java_dev_trackforge_player_engine_audio_NativeTagReader_nativeReadTags(
    JNIEnv* env, jobject /*thiz*/, jint fd, jstring jname) {
    std::string name;
    if (jname != nullptr) {
        const char* chars = env->GetStringUTFChars(jname, nullptr);
        if (chars != nullptr) {
            name = chars;
            env->ReleaseStringUTFChars(jname, chars);
        }
    }
    Pairs pairs;
    try {
        pairs = readAll(fd, name);
    } catch (const std::exception& e) {
        TF_TAG_LOG("TagLib read failed for %s: %s", name.c_str(), e.what());
        return nullptr;
    } catch (...) {
        TF_TAG_LOG("TagLib read failed for %s", name.c_str());
        return nullptr;
    }
    if (pairs.empty()) return nullptr;

    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) return nullptr;
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(pairs.size() * 2), stringClass, nullptr);
    if (array == nullptr) return nullptr;
    jsize i = 0;
    for (const auto& [key, value] : pairs) {
        jstring k = toJava(env, TagLib::String(key, TagLib::String::UTF8));
        jstring v = toJava(env, value);
        if (k == nullptr || v == nullptr) {
            // OOM: Kotlin only catches UnsatisfiedLinkError, so clear the pending exception and
            // report "unreadable" (the caller falls back to MediaMetadataRetriever).
            if (k != nullptr) env->DeleteLocalRef(k);
            if (v != nullptr) env->DeleteLocalRef(v);
            env->ExceptionClear();
            return nullptr;
        }
        env->SetObjectArrayElement(array, i++, k);
        env->SetObjectArrayElement(array, i++, v);
        env->DeleteLocalRef(k);
        env->DeleteLocalRef(v);
    }
    return array;
}
