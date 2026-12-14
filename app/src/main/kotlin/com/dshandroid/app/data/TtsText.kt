package com.dshandroid.app.data

/** Default per-utterance cap for on-device TTS (engines stall far below their max input length). */
const val TTS_DEFAULT_CHUNK_CHARS: Int = 900

private val TTS_WHITESPACE_RUN = Regex("\\s+")
private val TTS_PARAGRAPH_BREAK = Regex("\\n[ \\t]*\\n")

/**
 * Splits [text] into speakable chunks of at most [maxChars] characters, in order.
 *
 * Paragraphs (blank-line separated) are packed greedily into a chunk, joined by a
 * blank line; a paragraph that does not fit starts a new chunk. A paragraph longer
 * than [maxChars] is flattened and split at sentence boundaries (sentences pack
 * greedily, joined by one space); a sentence longer than [maxChars] splits by
 * words, and a word longer than [maxChars] is hard-split at the cap without
 * breaking surrogate pairs. Pure: no Android imports, so JVM tests cover the
 * whole policy.
 */
fun chunkForSpeech(text: String, maxChars: Int = TTS_DEFAULT_CHUNK_CHARS): List<String> {
  require(maxChars > 0) { "maxChars must be positive" }
  val paragraphs = text
    .replace("\r\n", "\n")
    .replace('\r', '\n')
    .split(TTS_PARAGRAPH_BREAK)
    .map { it.trim() }
    .filter { it.isNotEmpty() }
  if (paragraphs.isEmpty()) return emptyList()

  val chunks = mutableListOf<String>()
  var current: String? = null
  fun flush() {
    current?.let { chunks.add(it) }
    current = null
  }
  for (paragraph in paragraphs) {
    if (paragraph.length > maxChars) {
      flush()
      chunks.addAll(splitOversizedParagraph(paragraph, maxChars))
      continue
    }
    val ongoing = current
    if (ongoing == null) {
      current = paragraph
    } else if (ongoing.length + 2 + paragraph.length <= maxChars) {
      current = ongoing + "\n\n" + paragraph
    } else {
      flush()
      current = paragraph
    }
  }
  flush()
  return chunks
}

/** Splits one over-cap paragraph into <= [maxChars] pieces: sentences, then words, then hard cuts. */
private fun splitOversizedParagraph(paragraph: String, maxChars: Int): List<String> {
  val pieces = mutableListOf<String>()
  var sentencePack: String? = null
  fun flushSentencePack() {
    sentencePack?.let { pieces.add(it) }
    sentencePack = null
  }
  for (sentence in splitSentences(paragraph)) {
    if (sentence.length > maxChars) {
      flushSentencePack()
      pieces.addAll(splitLongSentence(sentence, maxChars))
      continue
    }
    val ongoing = sentencePack
    if (ongoing == null) {
      sentencePack = sentence
    } else if (ongoing.length + 1 + sentence.length <= maxChars) {
      sentencePack = ongoing + " " + sentence
    } else {
      flushSentencePack()
      sentencePack = sentence
    }
  }
  flushSentencePack()
  return pieces
}

/** Splits one over-cap sentence by words; over-cap words are hard-split. */
private fun splitLongSentence(sentence: String, maxChars: Int): List<String> {
  val pieces = mutableListOf<String>()
  var wordPack: String? = null
  fun flushWordPack() {
    wordPack?.let { pieces.add(it) }
    wordPack = null
  }
  for (word in sentence.split(' ')) {
    if (word.isEmpty()) continue
    if (word.length > maxChars) {
      flushWordPack()
      pieces.addAll(hardSplit(word, maxChars))
      continue
    }
    val ongoing = wordPack
    if (ongoing == null) {
      wordPack = word
    } else if (ongoing.length + 1 + word.length <= maxChars) {
      wordPack = ongoing + " " + word
    } else {
      flushWordPack()
      wordPack = word
    }
  }
  flushWordPack()
  return pieces
}

/** Hard-cuts [word] into <= [maxChars] pieces, never splitting a surrogate pair when avoidable. */
private fun hardSplit(word: String, maxChars: Int): List<String> {
  val pieces = mutableListOf<String>()
  var rest = word
  while (rest.length > maxChars) {
    var cut = maxChars
    if (cut > 1 && rest[cut - 1].isHighSurrogate()) cut--
    pieces.add(rest.substring(0, cut))
    rest = rest.substring(cut)
  }
  if (rest.isNotEmpty()) pieces.add(rest)
  return pieces
}

/**
 * Splits a paragraph into sentences on `.`/`!`/`?` runs (plus closing quotes/brackets)
 * followed by a space or end of text, so decimals like `3.14` stay intact. Internal
 * whitespace is flattened to single spaces.
 */
private fun splitSentences(paragraph: String): List<String> {
  val flat = paragraph.replace(TTS_WHITESPACE_RUN, " ").trim()
  val sentences = mutableListOf<String>()
  var start = 0
  var i = 0
  while (i < flat.length) {
    val c = flat[i]
    if (c == '.' || c == '!' || c == '?') {
      var j = i + 1
      while (j < flat.length && (flat[j] == '.' || flat[j] == '!' || flat[j] == '?')) j++
      while (j < flat.length && (flat[j] == '"' || flat[j] == '\'' || flat[j] == ')' || flat[j] == ']')) j++
      if (j >= flat.length || flat[j] == ' ') {
        sentences.add(flat.substring(start, j).trim())
        var k = j
        while (k < flat.length && flat[k] == ' ') k++
        start = k
        i = k
        continue
      }
      i = j
      continue
    }
    i++
  }
  if (start < flat.length) sentences.add(flat.substring(start).trim())
  return sentences.filter { it.isNotEmpty() }
}
