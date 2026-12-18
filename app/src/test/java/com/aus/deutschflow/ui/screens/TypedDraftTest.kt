package com.aus.deutschflow.ui.screens

import com.aus.deutschflow.ui.screens.TypedDraft.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** NF-004 / IR-001: a typed sentence leaves the field only for ITS request's success. */
class TypedDraftTest {
    private val text = "Guten Morgen"
    private val key = "vm1:1"

    @Test fun waitsWhileNoResultExists() =
        assertEquals(Outcome.WAIT, TypedDraft.resolve(key, text, text, null, false))

    @Test fun clearsWhenItsOwnRequestSucceeded() =
        assertEquals(Outcome.CLEAR, TypedDraft.resolve(key, text, text, key, true))

    @Test fun keepsTheDraftWhenItsOwnRequestFailed() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(key, text, text, key, false))

    @Test fun neverClearsNewerEdits() =
        assertEquals(Outcome.KEEP, TypedDraft.resolve(key, text, "Guten Abend", key, true))

    @Test fun anotherRequestsSuccessDoesNotClear() =
        assertEquals(Outcome.WAIT, TypedDraft.resolve(key, text, text, "vm1:0", true))

    @Test fun aKeyFromAnEarlierProcessNeverMatches() =
        assertEquals(Outcome.WAIT, TypedDraft.resolve("oldvm:1", text, text, "newvm:1", true))
}
