package com.allen0125.tootspeak.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportPlannerTest {
    private fun file(vararg path: String) = SourceFile(path.toList(), "content://test/" + path.joinToString("/"))

    @Test
    fun pairsByNameThenLooseNameThenNumber() {
        val audios = listOf(file("NCE2-01.mp3"), file("02 - A Private Conversation.mp3"), file("NCE2-03.mp3"))
        val texts = listOf(file("NCE2-01.lrc"), file("02_a_private_conversation.lrc"), file("03.txt"))
        val (pairs, orphans) = ImportPlanner.pair(audios, texts)
        assertTrue(orphans.isEmpty())
        assertEquals("NCE2-01.lrc", pairs.first { it.audio.name == "NCE2-01.mp3" }.transcript?.name)
        assertEquals("02_a_private_conversation.lrc", pairs.first { it.audio.name.startsWith("02") }.transcript?.name)
        assertEquals("03.txt", pairs.first { it.audio.name == "NCE2-03.mp3" }.transcript?.name)
    }

    @Test
    fun prefersLrcOverTxtWithTheSameName() {
        val (pairs, orphans) = ImportPlanner.pair(listOf(file("01.mp3")), listOf(file("01.txt"), file("01.lrc")))
        assertEquals("01.lrc", pairs.single().transcript?.name)
        assertEquals(listOf("01.txt"), orphans.map { it.name })
    }

    @Test
    fun singleAudioAndTranscriptAlwaysPair() {
        val (pairs, _) = ImportPlanner.pair(listOf(file("recording.m4a")), listOf(file("text.lrc")))
        assertEquals("text.lrc", pairs.single().transcript?.name)
    }

    @Test
    fun foldsMediaSubfoldersIntoTheirBook() {
        val files = listOf(
            file("NCE2", "mp3", "Lesson 01 A private conversation.mp3"),
            file("NCE2", "mp3", "Lesson 02 Breakfast or lunch.mp3"),
            file("NCE2", "lrc", "Lesson 01 A private conversation.lrc"),
            file("NCE2", "lrc", "Lesson 02 Breakfast or lunch.lrc"),
            file("第三册", "01.mp3"),
            file("第三册", "02.mp3"),
            file("第二册", "01.mp3"),
            file("第二册", "02.mp3"),
            file("notes.pdf"),
        )
        val groups = ImportPlanner.scan("English", files)
        assertEquals(listOf("NCE2", "第二册", "第三册"), groups.map { it.name })
        val nce = groups.first()
        assertEquals(listOf("A private conversation", "Breakfast or lunch"), nce.items.map { it.title })
        assertTrue(nce.items.all { it.transcript != null })
    }

    @Test
    fun folderPerLessonUsesTheFolderName() {
        val files = listOf(
            file("Book", "Unit 1 Greetings", "audio.mp3"),
            file("Book", "Unit 1 Greetings", "audio.lrc"),
            file("Book", "Unit 2 Shopping", "audio.mp3"),
        )
        val groups = ImportPlanner.scan("Root", files)
        assertEquals(1, groups.size)
        assertEquals("Book", groups[0].name)
        assertEquals(listOf("Greetings", "Shopping"), groups[0].items.map { it.title })
        assertEquals("audio.lrc", groups[0].items[0].transcript?.name)
        assertNull(groups[0].items[1].transcript)
    }

    @Test
    fun titlesDropSharedLabelsAndNumbering() {
        assertEquals(
            listOf("Excuse me", "Is this your shirt"),
            ImportPlanner.lessonTitles(listOf("001&002－Excuse me", "003&004－Is this your shirt"), listOf(null, null)),
        )
        assertEquals("Please send me a card", ImportPlanner.cleanTitle("Lesson 3 Please send me a card"))
        // No letters in the file name: fall back to the LRC title
        assertEquals(listOf("A Rainy Morning"), ImportPlanner.lessonTitles(listOf("07"), listOf("A Rainy Morning")))
    }

    @Test
    fun naturalOrderComparesNumbersByValue() {
        val sorted = listOf("Lesson 10", "Lesson 2", "lesson 1").sortedWith(NaturalOrder)
        assertEquals(listOf("lesson 1", "Lesson 2", "Lesson 10"), sorted)
        assertTrue(NaturalOrder.compare(ImportPlanner.naturalKey("第二册"), ImportPlanner.naturalKey("第三册")) < 0)
    }

    @Test
    fun distinguishingNumberSkipsSharedBookNumber() {
        val files = listOf(file("NCE2-07.mp3"), file("NCE2-08.mp3"))
        assertEquals(listOf(7, 8), ImportPlanner.distinguishingNumbers(files).values.sorted())
    }
}
