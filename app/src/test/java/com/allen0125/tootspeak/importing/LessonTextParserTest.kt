package com.allen0125.tootspeak.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class LessonTextParserTest {

    @Test
    fun parsesLrcWithMetadataAndRepeatedTags() {
        val raw = """
            [ti:A Private Conversation]
            [ar:Someone]
            [00:01.20]Lesson 1
            [00:05.00][01:30.00]Last week I went to the theatre.
            [00:09.5]I had a very good seat.
            [00:12.00]www.example.com 精品英语
        """.trimIndent()
        val parsed = LessonTextParser.parse(raw, "lrc")
        assertEquals("A Private Conversation", parsed.title)
        assertTrue(parsed.hasTimestamps)
        assertEquals(listOf(1.2, 5.0, 9.5, 90.0), parsed.lines.map { it.time })
        assertEquals("Last week I went to the theatre.", parsed.lines[1].text)
        assertEquals(parsed.lines[1].text, parsed.lines[3].text)
    }

    @Test
    fun detectsLrcByContentWhateverTheExtension() {
        val parsed = LessonTextParser.parse("[00:01.00]Hello there.\n[00:02.00]How are you?", "txt")
        assertEquals(2, parsed.lines.size)
        assertEquals(1.0, parsed.lines[0].time!!, 1e-9)
    }

    @Test
    fun keepsEnglishPartOfBilingualLines() {
        assertEquals("I had a very good seat.", LessonTextParser.clean("I had a very good seat. 我的座位很好。"))
        // A Chinese-only line is not study text
        assertFalse(LessonTextParser.isStudyText("我的座位很好。"))
    }

    @Test
    fun fixesCommonTypographicGlitches() {
        assertEquals("It cost 5,000 pounds.", LessonTextParser.clean("It cost 5, 000 pounds."))
        assertEquals("Mr. Scott said: 'Come in!'", LessonTextParser.clean("Mr.Scott said:'Come in !'"))
        assertEquals("Wait — please.", LessonTextParser.clean("Wait--please."))
        assertEquals("£5", LessonTextParser.clean("￡5"))
        assertEquals("It's mine.", LessonTextParser.clean("It’s   mine."))
    }

    @Test
    fun splitsLongPlainParagraphsIntoSentences() {
        val paragraph = "Mr. Jones was waiting at the station for the early train to London. It was late again. " +
            "He looked at his watch and sighed because the platform was already crowded with commuters."
        val parsed = LessonTextParser.parse(paragraph, "txt")
        assertNull(parsed.title)
        assertEquals(3, parsed.lines.size)
        assertTrue(parsed.lines[0].text.startsWith("Mr. Jones"))
        assertFalse(parsed.hasTimestamps)
    }

    @Test
    fun decodesGb18030AndUtf16() {
        val text = "[00:01.00]Hello 你好"
        assertEquals(text, LessonTextParser.decode(text.toByteArray(Charset.forName("GB18030"))))
        assertEquals(text, LessonTextParser.decode(text.toByteArray(Charsets.UTF_16)))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()
        assertEquals(text, LessonTextParser.decode(bom))
    }
}
