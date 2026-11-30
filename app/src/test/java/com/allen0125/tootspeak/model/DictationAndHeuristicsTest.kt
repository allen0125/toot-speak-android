package com.allen0125.tootspeak.model

import com.allen0125.tootspeak.importing.LessonHeuristics
import com.allen0125.tootspeak.ui.studio.RetellingScorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationAndHeuristicsTest {

    @Test
    fun perfectDictationScoresFull() {
        val e = DictationDiffEngine.evaluate("I didn't go to the theatre.", "i didn’t go to the theatre")
        assertEquals(1.0, e.accuracy, 1e-9)
        assertTrue(e.tokens.all { it is DictationToken.Exact })
    }

    @Test
    fun classifiesMissesAndNearMisses() {
        val e = DictationDiffEngine.evaluate("Last week I went to the theatre.", "last week I went theatr")
        assertTrue(e.tokens[4] is DictationToken.MissedWeakForm) // "to"
        assertTrue(e.tokens[5] is DictationToken.MissedWeakForm) // "the"
        assertTrue(e.tokens[6] is DictationToken.NearMiss)       // "theatre" ~ "theatr"
        assertEquals(listOf("the", "to"), e.missedWeakWords)
        assertTrue(e.accuracy < 0.9)
    }

    @Test
    fun missingContentWordsAreReported() {
        val e = DictationDiffEngine.evaluate("The rain began just as I reached the bus stop.", "The rain began just as I the bus stop")
        assertEquals(listOf("reached"), e.missedContentWords)
    }

    @Test
    fun normalizeIgnoresPunctuationCaseAndThousands() {
        assertEquals("5000", DictationDiffEngine.normalize("5,000."))
        assertEquals("don't", DictationDiffEngine.normalize("“Don’t"))
    }

    @Test
    fun findsTheSpokenOpeningAndGuidingQuestion() {
        val lines = listOf(
            "Lesson 1",
            "A private conversation",
            "First listen and then answer the question.",
            "Why did the writer complain to the people behind him?",
            "Last week I went to the theatre.",
            "I had a very good seat.",
        )
        val opening = LessonHeuristics.opening(lines, "A Private Conversation")
        assertEquals(setOf(0, 1, 2, 3), opening.preamble)
        assertEquals("Why did the writer complain to the people behind him?", opening.question)
    }

    @Test
    fun neverHidesAWholeShortDialogue() {
        val opening = LessonHeuristics.opening(listOf("Lesson 1", "Excuse me"), "Excuse me")
        assertTrue(opening.preamble.isEmpty())
    }

    @Test
    fun liaisonAndGrammarCues() {
        val hints = LessonHeuristics.liaisonHints("I picked it up and went to bed.")
        assertTrue(hints.any { it.startsWith("连读") })
        assertTrue(hints.any { it.startsWith("弱读") })
        assertEquals("过去完成时：表示“过去的过去”先发生的动作", LessonHeuristics.grammarNote("She had gone home."))
        assertNull(LessonHeuristics.grammarNote("Good morning."))
    }

    @Test
    fun retellingRewardsAnchorsAndPunishesCopying() {
        val lesson = Lesson(
            id = "l", collectionID = "c", order = 1, title = "T", audioFilename = "audio.mp3",
            sentences = listOf(LessonSentence("l-s0", 0, 0.0, 3.0, "The rain began just as I reached the bus stop.")),
            retellingAnchors = listOf("开篇背景 (Setting)：rain / bus stop"),
        )
        val own = RetellingScorer.score("It started raining when the narrator arrived at the bus stop and waited there.", lesson)
        val copied = RetellingScorer.score("The rain began just as I reached the bus stop.", lesson)
        assertTrue(own.score > copied.score)
        assertEquals(25, RetellingScorer.score("Too short.", lesson).score)
    }
}
