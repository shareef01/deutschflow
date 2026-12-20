package com.aus.deutschflow.service

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/**
 * Live-provider tests are integration tests, kept apart from offline acceptance: they run only when asked
 * (`-e runLiveProvider true`) AND a key is stored. Otherwise they are reported SKIPPED - never PASSED - and
 * the stored key is not even read. Before this gate they returned early and were reported as passes.
 */
internal object LiveProviderGate {
    fun requireOptIn() = assumeTrue(
        "live provider test SKIPPED: opt in with -e runLiveProvider true (needs a stored key and network)",
        InstrumentationRegistry.getArguments().getString("runLiveProvider") == "true"
    )

    fun requireKey(apiKey: String) = assumeTrue("live provider test SKIPPED: no API key is stored on this device", apiKey.isNotBlank())
}
