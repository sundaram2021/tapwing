package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.LiveRequest
import org.junit.Test
import org.junit.Assert.*

class LiveRequestTest {
    @Test fun oneUtteranceKeepsAppAndQuery() {
        for (phrase in listOf("Open YouTube and search for Go + Rust","YouTube search Go + Rust",
            "search on you tube for Go + Rust","Search Go + Rust on YouTube","Open YouTube, then search Go + Rust",
            "YouTube kholo aur Go + Rust search karo","यूट्यूब पर Go + Rust सर्च करो")) {
            assertEquals(phrase,LiveRequest.Search("YouTube","Go + Rust"),LiveRequest.parse(phrase))
        }
        assertEquals(LiveRequest.Search("Test Library","Books"),LiveRequest.parse("Open Test Library and search Books"))
        assertEquals(LiveRequest.Search(null,"Dune"),LiveRequest.parse("Search here for Dune"))
    }
    @Test fun onlyExplicitVideoSuffixEnablesPlayback() {
        assertEquals(LiveRequest.Search("YouTube","Go",true),
            LiveRequest.parse("Open YouTube and search for Go and play the first video"))
        assertEquals(LiveRequest.Search("YouTube","Go then tap send"),
            LiveRequest.parse("Open YouTube and search Go then tap send"))
        assertEquals(LiveRequest.Search("Google","Go and play the first video"),
            LiveRequest.parse("Search Google for Go and play the first video"))
    }
    @Test fun noFreeFormActions() {
        assertNull(LiveRequest.parse("Ask ChatGPT how to open YouTube and search for Go"))
        assertNull(LiveRequest.parse("type open YouTube and search for Go"))
        assertEquals(LiveRequest.Incomplete,LiveRequest.parse("open YouTube and search for"))
        assertEquals(LiveRequest.Incomplete,LiveRequest.parse("search here for " + "a".repeat(301)))
        assertNull(LiveRequest.parse("Open YouTube and search x\nopen Messages"))
        assertEquals("type Delhi", LiveRequest.normalize("लिखो Delhi"))
        assertEquals("open YouTube",LiveRequest.normalize("यूट्यूब खोलो"))
        assertEquals("go back",LiveRequest.normalize("peeche jao"))
        assertEquals("tap Library",LiveRequest.normalize("Library pe tap karo"))
        assertTrue(LiveRequest.isQuestion("How do stars form?"))
        assertFalse(LiveRequest.isQuestion("send this message"))
    }
}
