package com.aus.deutschflow.kdf

import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Opt-in on-device KDF measurement (Round 4). Runs the algorithm the archive format
 * uses (PBKDF2WithHmacSHA256, 16-byte salt, 256-bit key) at 210,000 and 600,000
 * iterations, 15 derivations each after a discarded warm-up, and reports p50/p95/max
 * in milliseconds. No learner data, no network.
 *
 * Run on a PHYSICAL phone (an emulator result is a proxy only). With more than one device
 * attached, Gradle installs on ALL of them and removes the debug app afterwards, so set
 * ANDROID_SERIAL=<the one phone> first (or disconnect the others):
 *   ./gradlew connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.aus.deutschflow.kdf.KdfBenchmarkTest \
 *     -Pandroid.testInstrumentationRunnerArguments.kdfBenchmark=true
 * then read the `KDF_BENCHMARK` line from `adb logcat -d -s KdfBenchmark`.
 */
@RunWith(AndroidJUnit4::class)
class KdfBenchmarkTest {
    @Test
    fun measure() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("set -Pandroid.testInstrumentationRunnerArguments.kdfBenchmark=true", args.getString("kdfBenchmark") == "true")
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val random = SecureRandom()
        fun once(iterations: Int): Double {
            val salt = ByteArray(16).also { random.nextBytes(it) }
            val spec = PBEKeySpec("benchmark-passphrase".toCharArray(), salt, iterations, 256)
            val t = System.nanoTime()
            factory.generateSecret(spec).encoded
            return (System.nanoTime() - t) / 1e6
        }
        once(10_000)
        val out = StringBuilder("{\"device\":\"${android.os.Build.MODEL}\",\"sdk\":${android.os.Build.VERSION.SDK_INT},\"runs\":15")
        val status = Bundle()
        for (iterations in listOf(210_000, 600_000)) {
            val t = List(15) { once(iterations) }.sorted()
            val p50 = t[(0.5 * t.size).toInt().coerceAtMost(t.size - 1)]
            val p95 = t[kotlin.math.ceil(0.95 * t.size).toInt() - 1]
            out.append(",\"$iterations\":{\"p50Ms\":${p50.toLong()},\"p95Ms\":${p95.toLong()},\"maxMs\":${t.last().toLong()}}")
            status.putString("p95_$iterations", p95.toLong().toString())
        }
        out.append("}")
        Log.i("KdfBenchmark", "KDF_BENCHMARK $out")
        InstrumentationRegistry.getInstrumentation().sendStatus(0, status)
    }
}
