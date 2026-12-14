package com.dshandroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextTest {

  @Test fun blankTextProducesNoChunks() {
    assertTrue(chunkForSpeech("").isEmpty())
    assertTrue(chunkForSpeech("  \n\n \t ").isEmpty())
    assertEquals(listOf("Hello."), chunkForSpeech("  Hello.  "))
  }

  @Test fun shortParagraphsPackIntoOneChunkSeparatedByBlankLine() {
    assertEquals(
      listOf("Short one.\n\nTiny."),
      chunkForSpeech("Short one.\n\nTiny.", maxChars = 20),
    )
  }

  @Test fun paragraphsThatDoNotFitStartANewChunkInOrder() {
    assertEquals(
      listOf("aaaaaaaaaa", "bbbbbbbbbb", "cccccccccc"),
      chunkForSpeech("aaaaaaaaaa\n\nbbbbbbbbbb\n\ncccccccccc", maxChars = 20),
    )
  }

  // -- oversized paragraphs (#19 cycle 2) ----------------------------------------

  @Test fun oversizedParagraphSplitsAtSentenceBoundaries() {
    assertEquals(
      listOf("One two three.", "Four five six.", "Seven eight nine."),
      chunkForSpeech("One two three. Four five six. Seven eight nine.", maxChars = 20),
    )
  }

  @Test fun sentencesThatFitPackTogetherInsideOversizedParagraph() {
    assertEquals(
      listOf("One two. Three four.", "Five six seven eight", "nine."),
      chunkForSpeech("One two. Three four. Five six seven eight nine.", maxChars = 20),
    )
  }

  @Test fun longSentenceWithoutBreaksSplitsByWords() {
    assertEquals(
      listOf("alpha beta", "gamma", "delta"),
      chunkForSpeech("alpha beta gamma delta", maxChars = 10),
    )
  }

  @Test fun overlongWordHardSplitsAtCapWithoutLosingCharacters() {
    val chunks = chunkForSpeech("abcdefghijklmnop", maxChars = 10)
    assertEquals(listOf("abcdefghij", "klmnop"), chunks)
    assertTrue(chunks.all { it.length <= 10 })
  }

  @Test fun hardSplitNeverBreaksSurrogatePairs() {
    assertEquals(
      listOf("a", "😀", "b", "😀", "c"),
      chunkForSpeech("a😀b😀c", maxChars = 2),
    )
  }

  @Test fun packedParagraphBeforeOversizedParagraphKeepsOrder() {
    assertEquals(
      listOf("Short.", "One two three.", "Four five six."),
      chunkForSpeech("Short.\n\nOne two three. Four five six.", maxChars = 20),
    )
  }

  @Test fun crlfAndRepeatedBlankLinesNormalizeToParagraphBreaks() {
    assertEquals(
      listOf("One.\n\nTwo.\n\nThree."),
      chunkForSpeech("One.\r\n\r\nTwo.\n\n\nThree."),
    )
  }

  @Test fun defaultCapIsRespectedForVeryLongReply() {
    val text = "x".repeat(1500)
    val chunks = chunkForSpeech(text)
    assertTrue(chunks.all { it.length <= TTS_DEFAULT_CHUNK_CHARS })
    assertEquals(text, chunks.joinToString(""))
  }

  @Test fun nonPositiveMaxCharsIsRejected() {
    assertThrows(IllegalArgumentException::class.java) { chunkForSpeech("x", maxChars = 0) }
    assertThrows(IllegalArgumentException::class.java) { chunkForSpeech("x", maxChars = -1) }
  }
}
