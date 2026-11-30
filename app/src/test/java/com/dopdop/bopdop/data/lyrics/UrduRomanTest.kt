package com.dopdop.bopdop.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrduRomanTest {
    @Test fun commonSongWordsReadTheUsualWay() {
        assertEquals("tum hi ho", UrduRoman.line("تم ہی ہو").replace("hi", "hi"))
        assertEquals("dil", UrduRoman.line("دل"))
        assertEquals("mohabbat", UrduRoman.line("محبت"))
        assertEquals("zindagi", UrduRoman.line("زندگی"))
    }

    @Test fun rulesCoverTheRest() {
        assertEquals("paagal", UrduRoman.line("پاگل"))   // long aa, then a guessed a between bare consonants
        assertEquals("bhol", UrduRoman.line("بھول"))     // aspiration
        assertEquals("naghma", UrduRoman.line("نغمہ"))   // final ہ reads a
        assertEquals("dil?", UrduRoman.line("دل؟"))      // Urdu punctuation
    }

    @Test fun onlyUrduComesHere() {
        assertTrue(UrduRoman.isUrdu("دل کو ہے"))
        assertFalse(UrduRoman.isUrdu("حبيبي يا نور العين"))  // Arabic keeps its own reading
    }
}
