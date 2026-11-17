package dev.trackforge.player.engine.audio

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.After
import org.junit.Test

/** Separate library test APK: no app controllers, persistent library or user audio. */
class NativePlaybackRepairTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fixtures = mutableListOf<File>()
    @After fun release() { NativeEngine.release(); fixtures.forEach { it.delete() } }

    private fun wav(name: String, frequency: Double = 440.0): File {
        val frames = 48_000 * 3
        val bytes = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(frames * 4 + 36).put("WAVEfmt ".toByteArray())
        bytes.putInt(16).putShort(1).putShort(2).putInt(48_000).putInt(192_000).putShort(4).putShort(16)
        bytes.put("data".toByteArray()).putInt(frames * 4)
        repeat(frames) { frame ->
            val value = (kotlin.math.sin(frame * frequency * 2 * Math.PI / 48_000) * 1000).toInt().toShort()
            bytes.putShort(value).putShort(value)
        }
        return File(context.cacheDir, name).also { it.writeBytes(bytes.array()); fixtures += it }
    }
    private fun <T> withFd(file: File, action: (Int) -> T): T =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { action(it.fd) }
    private fun await(message: String, predicate: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 5000
        while (!predicate() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(10)
        com.google.common.truth.Truth.assertWithMessage(message).that(predicate()).isTrue()
    }

    @Test fun invalidDescriptorsRejectRecoverAndDoNotLeak() {
        val invalid = File(context.cacheDir, "repair-invalid.bin").also { it.writeText("not audio"); fixtures += it }
        withFd(invalid) { assertThat(NativeEngine.prepareFd(it,"invalid",3000)).isFalse() }
        NativeEngine.release()
        val before = File("/proc/self/fd").list()!!.size
        repeat(50) {
            withFd(invalid) { assertThat(NativeEngine.prepareFd(it,"invalid",3000)).isFalse() }
            NativeEngine.play()
            assertThat(NativeEngine.isPlaying()).isFalse()
            assertThat(NativeEngine.failureCode()).isNotEqualTo(0)
            NativeEngine.release()
        }
        val after = File("/proc/self/fd").list()!!.size
        assertThat(after).isAtMost(before + 2)
        withFd(wav("repair-valid.wav")) { assertThat(NativeEngine.prepareFd(it,"valid",3000)).isTrue() }
        assertThat(NativeEngine.failureCode()).isEqualTo(0)
        NativeEngine.play()
        await("valid PCM consumed") { NativeEngine.positionMs() > 100 }
        withFd(invalid) { assertThat(NativeEngine.prepareNextFd(it,"bad-next",3000)).isFalse() }
        assertThat(NativeEngine.preparedUri()).isEqualTo("valid")
        assertThat(NativeEngine.isPlaying()).isTrue()
        withFd(invalid) { bad ->
            assertThat(NativeEngine.prepareIncomingStems(intArrayOf(bad),arrayOf("bad"),longArrayOf(3000),0,"bad-stems")).isFalse()
        }
        assertThat(NativeEngine.preparedUri()).isEqualTo("valid")
        Log.i("TrackForgeRepair", "FD readback before=$before after=$after")
    }

    @Test fun realOboeTransportTransitionsStemsDspLoopsAndRebuild() {
        val first = wav("repair-first.wav")
        val second = wav("repair-second.wav",660.0)
        val route = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .joinToString { "${it.type}:${it.productName}" }
        Log.i("TrackForgeRepair", "device=${Build.MODEL} android=${Build.VERSION.RELEASE} abi=${Build.SUPPORTED_ABIS.first()} outputs=$route fixture=WAV PCM16 stereo 48000Hz")
        for (tempo in listOf(0.5f,1f,2f)) {
            withFd(first) { assertThat(NativeEngine.prepareFd(it,"first",3000)).isTrue() }
            NativeEngine.configureDsp(DspConfig(tempoRatio=tempo))
            NativeEngine.play();await("ordinary playback at $tempo") { NativeEngine.positionMs()>100 }
            NativeEngine.pause();val paused=NativeEngine.positionMs();Thread.sleep(100)
            assertThat(NativeEngine.positionMs()).isEqualTo(paused)
            NativeEngine.seekTo(500);NativeEngine.play();await("seek at $tempo") { NativeEngine.positionMs()>550 }
            withFd(second) { assertThat(NativeEngine.prepareNextFd(it,"second",3000)).isTrue() }
            NativeEngine.beginTransition(30);await("crossfade at $tempo") { NativeEngine.transitionComplete() }
            assertThat(NativeEngine.preparedUri()).isEqualTo("second");NativeEngine.clearTransitionComplete()
            withFd(first) { fd1 -> withFd(second) { fd2 ->
                assertThat(NativeEngine.prepareIncomingStems(intArrayOf(fd1,fd2),arrayOf("one","two"),longArrayOf(3000,3000),600,"stems")).isTrue()
            } }
            NativeEngine.beginVariantSwap(30);await("stem promotion") { NativeEngine.stemCount()==2 }
            assertThat(NativeEngine.preparedUri()).isEqualTo("stems")
            NativeEngine.setStemGains(floatArrayOf(0.3f,0.7f))
            NativeEngine.seekTo(600);NativeEngine.setLoop(600,800)
            await("loop wrap") { NativeEngine.loopWrapCount()>1 };NativeEngine.clearLoop()
            repeat(5) { NativeEngine.configureDsp(DspConfig(tempoRatio=tempo,reverbEnabled=it%2==0,eqEnabled=true));Thread.sleep(25) }
            NativeEngine.rebuildStream(48000,true,NativeEngine.positionMs())
            assertThat(NativeEngine.failureCode()).isEqualTo(0)
            await("route rebuild consumption") { NativeEngine.isPlaying() && !NativeEngine.isBuffering() }
            NativeEngine.release()
        }
        withFd(first) { assertThat(NativeEngine.prepareFd(it,"gapless-old",3000,2900)).isTrue() }
        withFd(second) { assertThat(NativeEngine.prepareNextFd(it,"gapless-new",3000)).isTrue() }
        NativeEngine.beginTransition(0);NativeEngine.play();await("natural gapless transition") { NativeEngine.transitionComplete() }
        assertThat(NativeEngine.preparedUri()).isEqualTo("gapless-new")
        val diagnostics=NativeEngine.callbackDiagnostics()
        assertThat(diagnostics[0]).isGreaterThan(0)
        assertThat(diagnostics[3]).isEqualTo(0)
        Log.i("TrackForgeRepair", "callbacks=${diagnostics[0]} maxNs=${diagnostics[1]} underrunBlocks=${diagnostics[2]} forbiddenWork=${diagnostics[3]}")
    }
}
