package com.aus.deutschflow.ui.screens

import com.aus.deutschflow.ui.screens.TypedDraft.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** NF-004: a typed sentence leaves the field only after a successful translation. */
class TypedDraftTest {
    private val text = "Guten Morgen"

    @Test fun waitsUntilTheRequestHasBeenSeenRunning() =
        assertEquals(Outcome.WAIT, TypedDraft.resolve(text, text, false, false, "", null))

    @Test fun recordsThatTheRequestIsRunning() =
        assertEquals(Outcome.SAW_BUSY, TypedDraft.resolve(text, text, false, true, "", null))

    @Test fun clearsAfterSuccess() =
        assertEquals(Outcome.CLEAR, TypedDraft.resolve(text, text, true, false, "Good morning", null))

    @Test fun keepsTheDraftWhenTheRequestFailed() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(text, text, true, false, "", "Translation failed"))

    @Test fun keepsTheDraftWhenThereIsNoTranslation() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(text, text, true, false, "", null))

    @Test fun keepsTheDraftWhenAnErrorAccompaniesATranslation() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(text, text, true, false, "Good morning", "Could not save"))

    @Test fun neverClearsNewerEdits() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(text, "Guten Abend", true, false, "Good morning", null))

    @Test fun staleOutcomeWhileBusyDoesNotClear() =
        assertEquals(Outcome.SAW_BUSY, TypedDraft.resolve(text, text, true, true, "Good morning", null))
}
