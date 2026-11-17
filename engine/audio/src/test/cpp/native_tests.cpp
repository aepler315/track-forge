#include "trackforge_engine.h"
#include "decode_lane.h"
#include "realtime_handoff.h"
#include <oboe/Oboe.h>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fcntl.h>
#include <thread>
#include <unistd.h>
#include <vector>
#include <filesystem>
#include <cmath>

thread_local bool inCallback = false;
std::atomic<int> callbackAllocations{0}, callbackFrees{0};
void* operator new(std::size_t n) { if (inCallback) ++callbackAllocations; if (void* p = std::malloc(n)) return p; throw std::bad_alloc(); }
void operator delete(void* p) noexcept { if (inCallback && p) ++callbackFrees; std::free(p); }
void operator delete(void* p, std::size_t) noexcept { ::operator delete(p); }
void* operator new[](std::size_t n) { return ::operator new(n); }
void operator delete[](void* p) noexcept { ::operator delete(p); }
int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)
void render(int n = 256) { float out[8192]{}; inCallback = true; oboe::callback.load()->onAudioReady(nullptr, out, n); inCallback = false; }
// [count] callbacks that advanced the transport, 1 ms apart. A callback whose lane(s)
// had not refilled yet holds the clock and reports buffering (R8.3-05); it is not
// counted, so position checks do not depend on host decode speed (BN-180).
// Bounded (~2 s) so a lane that never becomes ready still fails the position checks.
void renderAdvancing(int count) {
 for(int done=0,tries=0;done<count && tries<2000;++tries) {
  render(); if(!trackforge::Engine::Instance().IsBuffering()) ++done;
  std::this_thread::sleep_for(std::chrono::milliseconds(1));
 }
}
int fixture(const char* name, bool valid) {
 FILE* f = std::fopen(name, "wb");
 if (valid) {
  const uint32_t length = 48000 * 4;
  auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
  auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
  std::fwrite("RIFF",4,1,f);u32(length+36);std::fwrite("WAVEfmt ",8,1,f);u32(16);u16(1);u16(2);u32(48000);u32(192000);u16(4);u16(16);std::fwrite("data",4,1,f);u32(length);
  for(int i=0;i<48000;++i) { int16_t value=i<24000?4000:12000; std::fwrite(&value,2,1,f);std::fwrite(&value,2,1,f); }
 } else std::fwrite("not audio",9,1,f);
 std::fclose(f);return ::open(name,O_RDONLY);
}
int main() {
 using namespace trackforge;
 { DecodeLane lane; CHECK(!lane.Open(fixture("invalid.bin",false),"invalid",1000,0)); CHECK(!lane.IsOpen()); }
 auto& e=Engine::Instance();
 e.PrepareFd(fixture("a.wav",true),"a",1000,0);e.Play();std::this_thread::sleep_for(std::chrono::milliseconds(30));
 render(2048);
 e.PrepareNextFd(fixture("b.wav",true),"b",1000,0);e.BeginTransition(1);std::this_thread::sleep_for(std::chrono::milliseconds(30));render();
 CHECK(callbackAllocations==0);CHECK(callbackFrees==0);
 e.Release();
 // Reject both an empty stem set and a partially decodable incoming mix.
 { int good=fixture("partial-good.wav",true), bad=fixture("partial-bad.bin",false);
   CHECK(e.PrepareFd(good,"kept",1000,0));e.Play();
   CHECK(!e.PrepareIncomingStems(nullptr,nullptr,nullptr,0,0,"empty"));
   const int descriptors[]={good,bad};const char* uris[]={"good","bad"};const int64_t durations[]={1000,1000};
   CHECK(!e.PrepareIncomingStems(descriptors,uris,durations,2,0,"partial"));
   CHECK(e.PreparedUri()=="kept");CHECK(e.IsPlaying());e.Release();::close(good);::close(bad);
 }
 // Seek while a consumer is in flight; only post-ack PCM may be returned.
 { DecodeLane lane; CHECK(lane.Open(fixture("seek.wav",true),"seek",1000,0)); lane.Start();
   std::atomic<bool> run{true}; std::thread consumer([&] { float output[512]; while(run.load()) lane.PullInterleaved(output,256,2); });
   for(int i=0;i<100;++i) lane.Seek(i%2 ? 0 : 600);
   run.store(false);consumer.join();lane.Seek(600);
   for(int i=0;i<1000 && !lane.Ready(256);++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
   float output[512]; CHECK(lane.PullInterleaved(output,256,2)==256); CHECK(output[0]>0.3f); CHECK(lane.PositionMs()>=605); lane.Release();
 }
 // A discontinuity must flush actual signalsmith/limiter history, not just PCM rings.
 for(float tempo : {0.5f,2.f}) {
   DspBus bus;DspParams config;config.stretch.tempoRatio=tempo;config.limiterOn=true;bus.Configure(config);
   float input[1024], output[512];std::fill(input,input+1024,0.5f);
   for(int i=0;i<30;++i) {int frames=bus.SourceFramesFor(256);bus.Process(input,frames,output,256,2);}
   bus.RequestDiscontinuity();std::fill(input,input+1024,0.f);
   inCallback=true;
   for(int i=0;i<30;++i) {int frames=bus.SourceFramesFor(256);bus.Process(input,frames,output,256,2);for(float v:output) CHECK(std::fabs(v)<0.000001f);}
   inCallback=false;
 }
 // An incoming header may open while its later PCM reads fail. It must not promote.
 { const int bad=fixture("truncated.wav",true);::close(bad); FILE* f=std::fopen("truncated.wav","wb"); std::fclose(f);
   // Keep the complete WAV header but truncate its declared payload.
   const int header=fixture("truncated.wav",true);::close(header);
   std::filesystem::resize_file("truncated.wav",44);
   int good=fixture("healthy.wav",true), broken=::open("truncated.wav",O_RDONLY);
   CHECK(e.PrepareFd(good,"healthy",1000,0));e.Play();std::this_thread::sleep_for(std::chrono::milliseconds(20));
   CHECK(e.PrepareNextFd(broken,"broken",1000,0));std::this_thread::sleep_for(std::chrono::milliseconds(20));
   e.BeginTransition(10);render();CHECK(e.PreparedUri()=="healthy");CHECK(e.IsPlaying());CHECK(e.FailureCode()==4);e.Release();::close(good);::close(broken);
 }
 // One reader deliberately held across a reset; writer waits off callback.
 { RealtimeGate gate; std::atomic<bool> waiting{false}, entered{false}; std::thread writer;
   { RealtimeGate::Read reader(gate); CHECK(bool(reader)); writer=std::thread([&] {waiting=true;RealtimeGate::Write reset(gate);entered=true;});
     while(!waiting.load()) std::this_thread::yield();
     std::this_thread::sleep_for(std::chrono::milliseconds(2));CHECK(!entered.load());
     RealtimeGate::Read rejected(gate);CHECK(!bool(rejected));
   } writer.join();CHECK(entered.load());
 }
 // Real signalsmith DSP, rapid control edits and lifecycle publication.
 const int fdA=fixture("stress.wav",true), fdB=fixture("stress2.wav",true);
 for(float tempo : {0.5f,1.f,2.f}) {
   CHECK(e.PrepareFd(fdA,"stress",1000,0));e.Play();std::this_thread::sleep_for(std::chrono::milliseconds(20));
   DspParams config;config.stretch.tempoRatio=tempo;config.limiterOn=false;config.ditherOn=false;DspConfigure(config);
   CHECK(e.PrepareNextFd(fdB,"incoming",1000,0));e.BeginTransition(10);
   renderAdvancing(30);
   CHECK(e.PositionMs() >= static_cast<int>(tempo*160)-15); CHECK(e.PositionMs() <= static_cast<int>(tempo*160)+5);
   CHECK(e.PreparedUri()=="incoming");CHECK(e.TransitionComplete());e.ClearTransitionComplete();
   CHECK(!e.PrepareNextFd(fixture("badnext.bin",false),"badnext",1000,0));CHECK(e.PreparedUri()=="incoming");
   const int fds[]={fdA,fdB};const char* uris[]={"stem1","stem2"};const int64_t durations[]={1000,1000};
   CHECK(e.PrepareIncomingStems(fds,uris,durations,2,100,"stems"));e.BeginVariantSwap(10);
   renderAdvancing(30);
   CHECK(e.PreparedUri()=="stems");CHECK(e.StemCount()==2);CHECK(!e.TransitionComplete());
   e.SetLoop(100,200);
   renderAdvancing(90);
   CHECK(e.LoopWrapCount()>0);e.ClearLoop();e.Release();
 }
 CHECK(e.PrepareFd(fdA,"concurrent",1000,0));e.Play();
 std::atomic<bool> controlDone{false};
 std::thread controls([&] {for(int i=0;i<80;++i) {DspParams p;p.stretch.tempoRatio=(i%3==0?0.5f:2.f);p.reverb.enabled=i%2;DspConfigure(p);e.Seek(i%2?100:600);e.Pause();e.Play();e.PrepareNextFd(fdB,"next",1000,0);e.BeginTransition(1);e.RebuildStream(48000,true,100);}controlDone=true;});
 while(!controlDone.load()) {render();std::this_thread::sleep_for(std::chrono::milliseconds(1));}
 controls.join();e.Release();::close(fdA);::close(fdB);
 oboe::failOpen=true;CHECK(e.PrepareFd(fixture("output.wav",true),"output",1000,0));e.Play();CHECK(!e.IsPlaying());CHECK(e.FailureCode()==3);oboe::failOpen=false;e.Release();
 oboe::failStart=true;CHECK(e.PrepareFd(fixture("start.wav",true),"start",1000,0));e.Play();CHECK(!e.IsPlaying());CHECK(e.FailureCode()==3);oboe::failStart=false;e.Release();
 // Polled getters and loop edits never take the realtime gate (no silent callbacks).
 { const int fd=fixture("poll.wav",true); CHECK(e.PrepareFd(fd,"poll",1000,0)); e.Play();
   std::this_thread::sleep_for(std::chrono::milliseconds(30));
   const int64_t skipsBefore=callbackGateSkips.load();
   std::atomic<bool> run{true};
   std::thread renderer([&]{ while(run.load()) { render(256); std::this_thread::sleep_for(std::chrono::microseconds(500)); } });
   for(int i=0;i<400;++i) {
     CHECK(e.PreparedUri()=="poll"); CHECK(e.NextUri().empty());
     e.SetLoop(100,400); e.ClearLoop();
     std::this_thread::sleep_for(std::chrono::milliseconds(1));
   }
   e.SetLoop(100,400);
   std::this_thread::sleep_for(std::chrono::milliseconds(5));
   run.store(false); renderer.join();
   CHECK(callbackGateSkips.load()==skipsBefore);
   e.Release(); ::close(fd);
 }
 // Stem fader moves ramp over ~20 ms instead of stepping (§8.3 smoothing).
 { DspParams plain; plain.limiterOn=false; plain.ditherOn=false; DspConfigure(plain);
   const int s1=fixture("ramp1.wav",true), s2=fixture("ramp2.wav",true);
   const int fds[]={s1,s2}; const char* uris[]={"r1","r2"}; const int64_t durations[]={1000,1000};
   CHECK(e.PrepareStems(fds,uris,durations,2,0,"ramp")); const float unity[]={1.f,1.f}; e.SetStemGains(unity,2); e.Play();
   std::this_thread::sleep_for(std::chrono::milliseconds(30));
   float out[8192]{};
   auto renderInto=[&](int n){ inCallback=true; oboe::callback.load()->onAudioReady(nullptr,out,n); inCallback=false; };
   for(int i=0;i<4;++i) renderInto(256);
   const float before=out[0]; CHECK(before>0.2f);
   const float muted[]={0.f,0.f}; e.SetStemGains(muted,2);
   renderInto(256);
   CHECK(out[0]>0.9f*before);              // no step at the fader move
   CHECK(out[255*2]>0.f && out[255*2]<out[0]); // ramping down
   for(int i=0;i<6;++i) renderInto(256);    // > 20 ms at 48 kHz
   CHECK(out[255*2]==0.f);
   e.Release();::close(s1);::close(s2);
 }
 // Manual skip with 0 ms crossfade promotes the prepared next lane immediately.
 { const int a=fixture("skipA.wav",true), b=fixture("skipB.wav",true);
   CHECK(e.PrepareFd(a,"skipA",1000,0)); e.Play(); std::this_thread::sleep_for(std::chrono::milliseconds(20)); render();
   CHECK(e.PrepareNextFd(b,"skipB",1000,0)); std::this_thread::sleep_for(std::chrono::milliseconds(20));
   CHECK(e.PromoteNextNow());
   CHECK(e.PreparedUri()=="skipB"); CHECK(e.TransitionComplete()); CHECK(!e.HasNextPrepared()); CHECK(e.IsPlaying());
   CHECK(e.PositionMs()<50);
   CHECK(!e.PromoteNextNow());  // nothing left to promote
   e.ClearTransitionComplete(); e.Release(); ::close(a); ::close(b);
 }
 // §8.6 output policy: delivered integer format, rate policy with retry,
 // Auto performance mode, and rebuild after a disconnected route.
 { DspParams plain; plain.limiterOn=false; plain.ditherOn=false; DspConfigure(plain);
   OutputConfig cfg; cfg.bitDepth=16; e.ConfigureOutput(cfg);
   const int fd=fixture("fmt.wav",true); CHECK(e.PrepareFd(fd,"fmt",1000,0)); e.Play();
   int32_t info[6]{}; e.GetOutputInfo(info);
   CHECK(info[0]==48000); CHECK(info[1]==16); CHECK(info[2]>0); CHECK(info[5]==2);  // Auto → PowerSaving
   // Wait for decoded audio instead of a fixed sleep: under a loaded host the decoder can miss
   // 30 ms, and the first callbacks then emit underrun silence (not a format bug).
   int16_t pcm[1024]{};
   for(int tries=0; tries<200 && pcm[0]!=4000; ++tries) {
     std::this_thread::sleep_for(std::chrono::milliseconds(10));
     inCallback=true; for(int i=0;i<4;++i) oboe::callback.load()->onAudioReady(nullptr,pcm,256); inCallback=false;
   }
   CHECK(pcm[0]==4000); CHECK(pcm[1]==4000);  // 4000/32768 float → exact I16

   // Forced 96 kHz on a sink listing 48/96 kHz whose 96 kHz open fails → retry at 48 kHz.
   // A settings change never reopens mid-play (R8.6-06): it lands at the next start.
   OutputConfig forced; forced.forcedRateHz=96000; forced.supportedRates[0]=48000; forced.supportedRates[1]=96000; forced.supportedRateCount=2;
   oboe::failRates={96000};
   { const int before=oboe::opens; e.ConfigureOutput(forced); CHECK(oboe::opens==before); }
   e.GetOutputInfo(info); CHECK(info[0]==48000); CHECK(info[1]==16); CHECK(e.IsPlaying());
   e.Pause(); e.Play(); oboe::failRates.clear();
   e.GetOutputInfo(info); CHECK(info[0]==48000); CHECK(info[1]==0); CHECK(e.IsPlaying());
   { const int before=oboe::opens; e.Pause(); e.Play(); CHECK(oboe::opens==before); }  // no reopen loop after the fallback
   forced.supportedRates[0]=44100; e.ConfigureOutput(forced);
   e.GetOutputInfo(info); CHECK(info[0]==48000);
   e.Pause(); e.Play(); e.GetOutputInfo(info); CHECK(info[0]==96000);

   // Auto perf mode switches to LowLatency for the metronome, only at a start-from-pause.
   e.SetLoop(0,0); DspSetPracticeOverlay(0,true,120.f,4,4,0,0.5f,0);
   e.GetOutputInfo(info); CHECK(info[5]==2);
   e.Pause(); e.Play(); e.GetOutputInfo(info); CHECK(info[5]==1); CHECK(info[3]==2*info[2]);  // auto buffer = 2× burst
   DspSetPracticeOverlay(0,false,120.f,4,4,0,0.5f,0);
   e.Pause(); e.Play(); e.GetOutputInfo(info); CHECK(info[5]==2);

   // A device that grants no performance mode must not reopen on every resume.
   oboe::grantNoPerfMode=true; DspSetPracticeOverlay(0,true,120.f,4,4,0,0.5f,0);
   e.Pause(); e.Play();  // reopens asking for LowLatency; the device grants None
   e.GetOutputInfo(info); CHECK(info[5]==0);
   { const int before=oboe::opens; for(int i=0;i<3;++i){ e.Pause(); e.Play(); } CHECK(oboe::opens==before); }
   oboe::grantNoPerfMode=false; DspSetPracticeOverlay(0,false,120.f,4,4,0,0.5f,0);

   // A disconnected route is rebuilt off the callback, transport state preserved.
   const int opensBefore=oboe::opens; CHECK(!e.TakeRouteLost());
   oboe::errorCallback.load()->onErrorAfterClose(nullptr, oboe::Result::ErrorDisconnected);
   for(int i=0;i<500 && oboe::opens==opensBefore;++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
   // The stub counts the open midway through the rebuild; playing_ is restored after it (BN-160).
   for(int i=0;i<500 && !e.IsPlaying();++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
   CHECK(oboe::opens>opensBefore); CHECK(e.TakeRouteLost()); CHECK(!e.TakeRouteLost()); CHECK(e.IsPlaying());
   // A late error for a stream that was already replaced must not reopen the live one.
   { oboe::AudioStream stale; const int before=oboe::opens;
     oboe::errorCallback.load()->onErrorAfterClose(&stale, oboe::Result::ErrorDisconnected);
     std::this_thread::sleep_for(std::chrono::milliseconds(30));
     CHECK(oboe::opens==before); CHECK(e.TakeRouteLost()); CHECK(e.IsPlaying()); }
   // Any other fatal error closes the stream too: rebuild it, but it is not a route change.
   { const int before=oboe::opens;
     oboe::errorCallback.load()->onErrorAfterClose(nullptr, oboe::Result::ErrorInternal);
     for(int i=0;i<500 && oboe::opens==before;++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
     for(int i=0;i<500 && !e.IsPlaying();++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
     CHECK(oboe::opens>before); CHECK(!e.TakeRouteLost()); CHECK(e.IsPlaying()); }
   e.Release(); ::close(fd); e.ConfigureOutput(OutputConfig{});
 }
 // R8.1-01: a crossfade promotion and a cancel mid-crossfade never reset a front end
 // on the callback; the released front is cleared by the maintenance thread and a
 // pre-cleared spare is swapped in. Allocation-free throughout (counter above).
 { DspParams p; p.stretch.tempoRatio=0.8f; p.limiterOn=false; p.ditherOn=false; DspConfigure(p);
   const int a=fixture("spareA.wav",true), b=fixture("spareB.wav",true), c=fixture("spareC.wav",true);
   CHECK(e.PrepareFd(a,"spareA",1000,0)); e.Play(); std::this_thread::sleep_for(std::chrono::milliseconds(30));
   for(int i=0;i<4;++i) render();  // the prepare's §8.10 discontinuity lands before the window
   const int64_t resetsBefore=callbackFrontResets.load(), allocBefore=callbackAllocations.load();
   CHECK(e.PrepareNextFd(b,"spareB",1000,0)); std::this_thread::sleep_for(std::chrono::milliseconds(30));
   e.BeginTransition(20);
   for(int i=0;i<8;++i) render();
   CHECK(e.TransitionComplete()); e.ClearTransitionComplete();
   CHECK(callbackFrontResets.load()==resetsBefore);
   for(int i=0;i<200 && DspBus::Instance().HasDirtyFront();++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
   CHECK(!DspBus::Instance().HasDirtyFront());  // cleared off the callback
   CHECK(e.PrepareNextFd(c,"spareC",1000,0)); std::this_thread::sleep_for(std::chrono::milliseconds(30));
   e.BeginTransition(500);
   for(int i=0;i<4;++i) render();
   e.CancelNext(); render(); render();
   CHECK(callbackFrontResets.load()==resetsBefore);
   for(int i=0;i<200 && DspBus::Instance().HasDirtyFront();++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
   CHECK(!DspBus::Instance().HasDirtyFront());
   CHECK(DspBus::Instance().SpareFrontMisses()==0);
   CHECK(callbackAllocations.load()==allocBefore);
   CHECK(e.PreparedUri()=="spareB"); CHECK(e.IsPlaying());
   e.Release(); DspConfigure(DspParams{}); ::close(a); ::close(b); ::close(c);
 }
 CHECK(callbackBlockingWork==0);CHECK(callbackAllocations==0);CHECK(callbackFrees==0);
 std::printf("callback blocking work=%lld max ns=%lld underrun blocks=%lld\n",(long long)callbackBlockingWork.load(),(long long)callbackMaxNs.load(),(long long)callbackUnderruns.load());
 std::printf("native production checks: failures=%d callback allocations=%d frees=%d\n",failures,callbackAllocations.load(),callbackFrees.load());
 return failures?1:0;
}
