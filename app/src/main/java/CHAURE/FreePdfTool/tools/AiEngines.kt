package CHAURE.FreePdfTool.tools

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Shared text helpers for the offline "AI" features. Everything here is
// extractive (TF-IDF / BM25 sentence ranking) and runs fully on-device.
object TextAnalysis {

    val STOPWORDS: Set<String> = setOf(
        "a", "an", "the", "and", "or", "but", "if", "then", "else", "when", "at", "by", "for", "with", "about", "against",
        "between", "into", "through", "during", "before", "after", "above", "below", "to", "from", "up", "down", "in", "out",
        "on", "off", "over", "under", "again", "further", "once", "here", "there", "where", "why", "how", "all", "any", "both",
        "each", "few", "more", "most", "other", "some", "such", "no", "nor", "not", "only", "own", "same", "so", "than", "too",
        "very", "can", "will", "just", "should", "now", "is", "am", "are", "was", "were", "be", "been", "being", "have", "has",
        "had", "having", "do", "does", "did", "doing", "would", "could", "might", "must", "shall", "may", "of", "as", "this",
        "that", "these", "those", "it", "its", "he", "she", "they", "them", "his", "her", "their", "we", "our", "you", "your",
        "i", "me", "my", "us", "who", "whom", "which", "what", "also", "however", "therefore", "thus", "hence", "while",
        "because", "since", "although", "though", "upon", "within", "without", "per", "via", "etc", "eg", "ie", "vs", "figure",
        "fig", "table", "chapter", "section", "page", "pages", "one", "two", "three", "first", "second", "third", "new", "used",
        "using", "use", "may", "many", "much", "well", "make", "made", "like", "including", "include", "includes", "given",
        "based", "whether", "still", "yet", "even", "ever", "every", "either", "neither", "another", "among", "around",
        "across", "along", "toward", "towards", "onto", "off", "own", "s", "t", "re", "ve", "ll", "d", "m",
    )

    fun words(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        val s = text.lowercase()
        while (i < s.length) {
            val c = s[i]
            if (c.isLetterOrDigit()) {
                val start = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '-' || s[i] == '\'' || s[i] == '’')) i++
                var w = s.substring(start, i).trim('-', '\'', '’')
                // crude plural/possessive stem for matching only
                if (w.endsWith("'s") || w.endsWith("’s")) w = w.dropLast(2)
                if (w.length >= 2) {
                    out.add(w)
                    if (w.length > 4 && w.endsWith("ies")) out.add(w.dropLast(3) + "y")
                    if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) out.add(w.dropLast(1))
                    if (w.length > 4 && w.endsWith("ing")) out.add(w.dropLast(3))
                    if (w.length > 4 && w.endsWith("ed")) out.add(w.dropLast(2))
                }
            } else i++
        }
        return out
    }

    fun contentWords(text: String): List<String> = words(text).filter { it.length >= 2 && it !in STOPWORDS && !it.all { c -> c.isDigit() } }

    // Splits text into sentences, keeping page assignment.
    fun sentences(text: String, maxLen: Int = 520): List<String> {
        val clean = text.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{2,}"), "\n").trim()
        if (clean.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        fun flush() {
            val s = cur.toString().replace('\n', ' ').replace(Regex(" +"), " ").trim()
            if (s.isNotEmpty()) {
                if (s.length <= maxLen) out.add(s)
                else {
                    // Split very long run-ons on ; or , boundaries.
                    val parts = s.split(Regex("(?<=[;:])\\s+|(?<=,\\s)"))
                    val buf = StringBuilder()
                    for (p in parts) {
                        if (buf.isNotEmpty() && buf.length + p.length > maxLen) {
                            out.add(buf.toString().trim()); buf.setLength(0)
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(p)
                        if (buf.length >= maxLen) { out.add(buf.toString().trim()); buf.setLength(0) }
                    }
                    if (buf.isNotBlank()) out.add(buf.toString().trim())
                }
            }
            cur.setLength(0)
        }
        while (i < clean.length) {
            val c = clean[i]
            cur.append(c)
            val isEnd = c == '.' || c == '!' || c == '?' || c == '。' || c == '؟' || c == '!'
            if (isEnd) {
                // Sentence ends if next char is whitespace/newline, end of text, or the punctuation is followed by a closing quote then whitespace.
                var j = i + 1
                while (j < clean.length && (clean[j] == '"' || clean[j] == '\'' || clean[j] == '”' || clean[j] == ')' || clean[j] == ']')) {
                    cur.append(clean[j]); j++
                }
                val next = clean.getOrNull(j)
                val prevChar = clean.getOrNull(i - 1)
                val isAbbrev = c == '.' && cur.length <= 6 && cur.toString().trim().endsWith(".", ignoreCase = true) && cur.toString().trim().length <= 5
                val isNumberDot = c == '.' && i > 0 && clean.getOrNull(i - 1)?.isDigit() == true && next?.isDigit() == true
                val isDotLeader = c == '.' && (clean.getOrNull(i - 1) == '.' || next == '.')
                if (next == null || next.isWhitespace() || next == '\n') {
                    if (!isNumberDot && !isDotLeader && !isAbbrev) {
                        i = j
                        while (i < clean.length && clean[i] == ' ') i++
                        flush()
                        continue
                    }
                }
                i = j
                continue
            }
            if (c == '\n') {
                i++
                while (i < clean.length && clean[i] == '\n') i++
                if (cur.length > 0) flush()
                continue
            }
            i++
        }
        flush()
        return out
    }

    fun prettyWord(w: String): String = if (w.isEmpty()) w else w[0].uppercaseChar() + w.substring(1)
}

enum class SummaryStyle(val title: String) {
    QUICK("Quick summary"), BULLETS("Key points"), DETAILED("Detailed summary"),
}

data class SummaryResult(
    val title: String,
    val style: SummaryStyle,
    val lines: List<String>,
    val keywords: List<String>,
    val wordCount: Int,
    val sourcePages: Int,
) {
    val readingMinutes: Int get() = max(1, (wordCount + 199) / 200)
}

object Summarizer {

    fun summarize(pages: List<String>, style: SummaryStyle, title: String = ""): SummaryResult {
        val pageSentences = ArrayList<Pair<Int, String>>()
        for ((pi, page) in pages.withIndex()) {
            for (s in TextAnalysis.sentences(page)) {
                if (countWords(s) >= 6 && s.length >= 30) pageSentences.add(pi to s)
            }
        }
        val wordCount = pages.sumOf { countWords(it) }
        if (pageSentences.isEmpty()) {
            return SummaryResult(title, style, listOf("Not enough text was found to summarize (the PDF may be scanned or image-only — run OCR Searchable PDF first)."), emptyList(), wordCount, pages.size)
        }

        // Document frequency over sentences.
        val sentTokens = pageSentences.map { (_, s) -> TextAnalysis.contentWords(s) }
        val df = HashMap<String, Int>()
        val cf = HashMap<String, Int>()
        for (toks in sentTokens) {
            for (t in toks.toSet()) df[t] = (df[t] ?: 0) + 1
            for (t in toks) cf[t] = (cf[t] ?: 0) + 1
        }
        val n = pageSentences.size
        val idf = { t: String -> ln(1.0 + n.toDouble() / (1.0 + (df[t] ?: 0))) }

        // Normalize term frequencies, TF-IDF sentence vector.
        val vectors = ArrayList<Map<String, Double>>(n)
        val norms = DoubleArray(n)
        for (i in 0 until n) {
            val toks = sentTokens[i]
            val tf = HashMap<String, Int>()
            for (t in toks) tf[t] = (tf[t] ?: 0) + 1
            val vec = HashMap<String, Double>()
            var sumSq = 0.0
            for ((t, c) in tf) {
                val w = (1.0 + ln(c.toDouble())) * idf(t)
                vec[t] = w
                sumSq += w * w
            }
            vectors.add(vec)
            norms[i] = sqrt(sumSq).coerceAtLeast(1e-9)
        }
        // Centroid (average sentence vector) as the "document topic" signal.
        val centroid = HashMap<String, Double>()
        for (i in 0 until n) {
            val vec = vectors[i]
            val nrm = norms[i]
            for ((t, w) in vec) centroid[t] = (centroid[t] ?: 0.0) + w / nrm
        }
        val centroidNorm = sqrt(centroid.values.sumOf { it * it }).coerceAtLeast(1e-9)

        val scores = DoubleArray(n)
        for (i in 0 until n) {
            val vec = vectors[i]
            val nrm = norms[i]
            var dot = 0.0
            for ((t, w) in vec) dot += (w / nrm) * (centroid[t] ?: 0.0) / centroidNorm
            val (page, s) = pageSentences[i]
            val posBonus = 1.0 + 0.10 * (1.0 - page.toDouble() / (pages.size.coerceAtLeast(1) + 1))
            val len = countWords(s)
            val lenPenalty = if (len in 8..45) 1.0 else if (len > 70) 0.72 else 0.88
            val cue = if (Regex("\\b(conclusion|summary|in summary|key|important|therefore|main|result|goal|objective|purpose|overall)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)) 1.08 else 1.0
            val numberBonus = if (Regex("\\b\\d+(\\.\\d+)?%?\\b").containsMatchIn(s)) 1.04 else 1.0
            scores[i] = dot * posBonus * lenPenalty * cue * numberBonus
        }

        val desired = when (style) {
            SummaryStyle.QUICK -> 3
            SummaryStyle.BULLETS -> 7
            SummaryStyle.DETAILED -> 12
        }.coerceAtMost(max(1, n))
        val maxSentences = when (style) {
            SummaryStyle.QUICK -> 30
            SummaryStyle.BULLETS -> 60
            SummaryStyle.DETAILED -> 120
        }
        val selected = ArrayList<Int>()

        fun jaccard(a: Int, b: Int): Double {
            val sa = sentTokens[a].toSet()
            val sb = sentTokens[b].toSet()
            if (sa.isEmpty() || sb.isEmpty()) return 0.0
            var inter = 0
            for (t in sa) if (t in sb) inter++
            return inter.toDouble() / (sa.size + sb.size - inter)
        }

        while (selected.size < desired) {
            var best = -1
            var bestScore = -1e18
            for (i in 0 until n) {
                if (i in selected) continue
                var sc = scores[i]
                // MMR diversity penalty
                for (j in selected) {
                    val sim = jaccard(i, j)
                    sc *= (1.0 - 0.62 * sim)
                }
                // Avoid near-duplicate adjacent boilerplate even when not yet similar enough to be penalised fully
                for (j in selected) if (abs(i - j) <= 1 && jaccard(i, j) > 0.45) sc *= 0.3
                if (sc > bestScore) { bestScore = sc; best = i }
            }
            if (best < 0) break
            selected.add(best)
        }
        // Order selected sentences by document order for readability.
        selected.sort()
        val maxChars = if (style == SummaryStyle.BULLETS) 210 else 420
        val lines = selected.map { idx ->
            val s = pageSentences[idx].second
            if (s.length > maxChars) {
                val cut = s.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
                s.substring(0, cut).trimEnd(',', ';', ':', ' ') + "…"
            } else s
        }
        // Keywords: top content terms by frequency * idf, surface-form of the most common raw spelling.
        val surface = HashMap<String, MutableMap<String, Int>>()
        for ((_, s) in pageSentences) {
            for (w in TextAnalysis.words(s)) {
                val key = when {
                    w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
                    w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
                    else -> w
                }
                if (w in TextAnalysis.STOPWORDS || key in TextAnalysis.STOPWORDS) continue
                if (w.length < 4 || w.all { it.isDigit() }) continue
                val m = surface.getOrPut(key) { HashMap() }
                m[w] = (m[w] ?: 0) + 1
            }
        }
        val keywords = cf.entries.asSequence()
            .filter { it.key.length >= 4 && it.value >= 2 && it.key !in TextAnalysis.STOPWORDS }
            .map { (t, c) -> t to c * idf(t) * (1.0 + ln(1.0 + (df[t] ?: 0))) }
            .sortedByDescending { it.second }
            .take(10)
            .map { (t, _) -> surface[t]?.maxByOrNull { it.value }?.key ?: t }
            .distinct()
            .toList()
        return SummaryResult(title, style, lines, keywords, wordCount, pages.size)
    }

    fun countWords(text: String): Int = text.split(Regex("\\s+")).count { it.any { c -> c.isLetterOrDigit() } }

    fun toText(result: SummaryResult): String {
        val sb = StringBuilder()
        if (result.title.isNotBlank()) sb.append(result.title).append('\n')
        sb.append("${result.style.title} · ${result.sourcePages} page(s) · ~${result.readingMinutes} min read\n\n")
        for ((i, l) in result.lines.withIndex()) {
            if (result.style == SummaryStyle.BULLETS) sb.append("• $l\n")
            else sb.append(if (result.style == SummaryStyle.DETAILED) "[${i + 1}] $l\n\n" else l + if (i < result.lines.size - 1) " " else "\n")
        }
        if (result.keywords.isNotEmpty()) sb.append("\nKeywords: ").append(result.keywords.joinToString(", ")).append('\n')
        sb.append("\n— Generated offline in FreePdfTool with extractive summarization (sentences come from the document itself).\n")
        return sb.toString()
    }

    fun toBlocks(result: SummaryResult): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        blocks.add(DocBlock.Heading(1, result.style.title + if (result.title.isNotBlank()) " — ${result.title}" else ""))
        blocks.add(DocBlock.Paragraph("${result.sourcePages} page(s) · ${result.wordCount} words · about ${result.readingMinutes} min reading time"))
        if (result.style == SummaryStyle.BULLETS) {
            blocks.add(DocBlock.ListBlock(result.lines.map { listOf(Span(it)) }, ordered = false))
        } else if (result.style == SummaryStyle.DETAILED) {
            for ((i, l) in result.lines.withIndex()) blocks.add(DocBlock.Paragraph("${i + 1}. $l"))
        } else {
            blocks.add(DocBlock.Paragraph(result.lines.joinToString(" ")))
        }
        if (result.keywords.isNotEmpty()) {
            blocks.add(DocBlock.Rule)
            blocks.add(DocBlock.Paragraph(listOf(Span("Keywords: ", bold = true), Span(result.keywords.joinToString(", ")))))
        }
        blocks.add(DocBlock.Paragraph("Generated offline by FreePdfTool — extractive summary: every sentence is taken directly from the source PDF.", align = FlowAlign.LEFT))
        return blocks
    }
}

/* ============================== Chat with PDF ============================== */

data class ChatCitation(val page: Int, val excerpt: String)

data class ChatAnswer(
    val text: String,
    val citations: List<ChatCitation>,
    val matched: Boolean,
    val mode: String,
    val suggestion: String? = null,
)

// Offline "Chat with PDF": retrieval + extractive answering. It does not
// generate new prose — it finds and quotes the sentences that answer you.
class ChatIndex(pages: List<String>) {

    private data class Sent(val page: Int, val text: String, val tokens: List<String>, val tf: Map<String, Int>, val pos: Int)

    private val sentences: List<Sent>
    private val idf = HashMap<String, Double>()
    private val avgLen: Double
    val pageCount: Int = pages.size
    val sentenceCount: Int

    init {
        val list = ArrayList<Sent>()
        var pos = 0
        for ((pi, page) in pages.withIndex()) {
            for (s in TextAnalysis.sentences(page)) {
                if (s.length < 12) continue
                val toks = TextAnalysis.contentWords(s)
                if (toks.isEmpty()) continue
                val tf = HashMap<String, Int>()
                for (t in toks) tf[t] = (tf[t] ?: 0) + 1
                list.add(Sent(pi, s, toks, tf, pos++))
                if (list.size >= 24000) break
            }
            if (list.size >= 24000) break
        }
        sentences = list
        sentenceCount = list.size
        avgLen = if (list.isEmpty()) 1.0 else list.sumOf { it.tokens.size }.toDouble() / list.size
        val df = HashMap<String, Int>()
        for (s in list) for (t in s.tf.keys) df[t] = (df[t] ?: 0) + 1
        val n = list.size.coerceAtLeast(1)
        for ((t, c) in df) idf[t] = ln(1.0 + (n - c + 0.5) / (c + 0.5))
    }

    private val questionWords = setOf("what", "which", "who", "whom", "whose", "when", "where", "why", "how", "is", "are", "was", "were", "do", "does", "did", "can", "could", "should", "would", "will", "has", "have", "had", "the", "a", "an", "of", "in", "on", "to", "for", "about", "tell", "me", "explain", "describe", "give", "list", "define", "mean", "meaning", "according", "document", "pdf", "text", "please", "summary", "summarize", "summarise")

    fun ask(question: String): ChatAnswer {
        val q = question.trim()
        if (q.isEmpty()) return ChatAnswer("Ask a question about this PDF.", emptyList(), false, "empty")
        if (sentences.isEmpty()) {
            return ChatAnswer(
                "I couldn't find any selectable text in this PDF. It may be a scanned image — run OCR Searchable PDF first, then ask again.",
                emptyList(), false, "no-text",
            )
        }
        val lower = q.lowercase()
        val wantsSummary = Regex("\\b(summarize|summarise|summary|overview|main points|key points|tl;?dr)\\b").containsMatchIn(lower)
        val rawTokens = TextAnalysis.words(q)
        val qTokens = rawTokens.filter { it !in questionWords && it !in TextAnalysis.STOPWORDS && it.length >= 2 }.distinct()
        if (wantsSummary || qTokens.isEmpty()) {
            // Build a quick summary directly from the index using keyword-heavy sentences.
            val top = rankByKeywords(emptyList()).take(3)
            if (top.isEmpty()) return ChatAnswer("Not enough text to summarize.", emptyList(), false, "summary")
            return ChatAnswer(top.joinToString(" ") { it.text }, top.map { ChatCitation(it.page + 1, it.text) }, true, "summary")
        }

        // Question type heuristics.
        val asksCount = Regex("\\b(how many|how much|number of|count|total)\\b").containsMatchIn(lower)
        val asksWhen = Regex("\\b(when|what year|which year|what date|which date|deadline|date)\\b").containsMatchIn(lower)
        val asksWho = Regex("\\b(who|whose|whom|author|by whom)\\b").containsMatchIn(lower)
        val asksWhere = Regex("\\b(where|location|place|city|country)\\b").containsMatchIn(lower)
        val qBigrams = rawTokens.windowed(2).map { it.joinToString(" ") }.filter { !it.split(' ').all { w -> w in TextAnalysis.STOPWORDS || w in questionWords } }

        val n = sentences.size
        val scores = DoubleArray(n)
        var maxScore = 0.0
        val k1 = 1.4
        val b = 0.72
        for ((i, s) in sentences.withIndex()) {
            var score = 0.0
            for (t in qTokens) {
                val f = s.tf[t] ?: continue
                val w = idf[t] ?: 0.0
                val denom = f + k1 * (1 - b + b * s.tokens.size / avgLen)
                score += w * (f * (k1 + 1)) / denom
            }
            if (score <= 0.0) continue
            // Coverage: how many distinct question terms the sentence contains.
            val covered = qTokens.count { it in s.tf }
            score *= 0.55 + 0.45 * covered / qTokens.size
            // Exact phrase bonus.
            val sl = s.text.lowercase()
            for (bg in qBigrams) if (sl.contains(bg)) score += 1.6
            if (qTokens.size >= 2 && sl.contains(qTokens.joinToString(" ").takeIf { sl.contains(it) } ?: "\u0000")) score += 1.5
            // Type-specific boosts.
            if (asksCount && Regex("\\b\\d[\\d,.]*\\s*(%|percent|kg|km|m|cm|mm|mb|gb|kb|usd|inr|rs|₹|\\$|€|£|million|billion|thousand|lakh|crore|year|years|month|months|day|days|hour|hours)?\\b").containsMatchIn(sl)) score *= 1.3
            if (asksWhen && (Regex("\\b(1[0-9]{3}|20[0-9]{2})\\b").containsMatchIn(s.text) || Regex("\\b(january|february|march|april|may|june|july|august|september|october|november|december|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s.text))) score *= 1.4
            if (asksWho && s.text.drop(1).any { it.isUpperCase() }) score *= 1.15
            if (asksWhere && Regex("\\b(in|at|near|from|london|delhi|mumbai|new york|california|india|usa|uk|europe|city|street|road)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s.text)) score *= 1.1
            // Prefer concise definitional sentences.
            if (Regex("\\bis (a|an|the)\\b|\\brefers to\\b|\\bmeans\\b|\\bdefined as\\b", RegexOption.IGNORE_CASE).containsMatchIn(sl) && Regex("\\b(what|define|meaning)\\b").containsMatchIn(lower)) score *= 1.25
            scores[i] = score
            if (score > maxScore) maxScore = score
        }
        if (maxScore <= 0.0) {
            return ChatAnswer(
                "I couldn't find anything about that in this PDF. I only quote sentences that exist in the document, so try different keywords from the text.",
                emptyList(), false, "extractive",
            )
        }
        val ranked = (0 until n).filter { scores[it] > 0.0 }.sortedByDescending { scores[it] }
        val best = ranked.first()
        val chosen = ArrayList<Int>()
        chosen.add(best)
        // Add up to two supporting sentences from the same sentence/paragraph (neighbouring index) or high-scoring distinct ones.
        val wantMore = if (Regex("\\b(list|explain|how|why|describe|compare|difference|advantages|benefits)\\b").containsMatchIn(lower)) 3 else 2
        for (idx in ranked.drop(1)) {
            if (chosen.size >= wantMore) break
            val bestScore = scores[best]
            if (scores[idx] < bestScore * 0.45) break
            val nearBest = abs(idx - best) == 1 && sentences[idx].page == sentences[best].page
            val distinctPageOrFar = abs(idx - best) > 1
            val wordSim = overlapRatio(sentences[idx], sentences[best])
            if (wordSim > 0.72) continue
            if (nearBest || (distinctPageOrFar && scores[idx] >= bestScore * 0.55)) chosen.add(idx)
        }
        chosen.sort()
        val picked = chosen.map { sentences[it] }
        // Compose extractive answer.
        val answerText = if (picked.size == 1) picked[0].text else picked.joinToString(" ") { it.text }
        val citations = picked.map { ChatCitation(it.page + 1, it.text) }
        val coverage = qTokens.count { t -> picked.any { t in it.tf } }
        val confident = coverage >= max(1, (qTokens.size * 0.6).toInt()) && qTokens.isNotEmpty()
        val hint = if (!confident) "Low match — this answer quotes the closest sentences I could find; try adding specific words from the PDF." else null
        return ChatAnswer(answerText, citations, true, "extractive", hint)
    }

    private fun overlapRatio(a: Sent, b: Sent): Double {
        val sa = a.tf.keys
        val sb = b.tf.keys
        if (sa.isEmpty() || sb.isEmpty()) return 0.0
        var inter = 0
        for (t in sa) if (t in sb) inter++
        return inter.toDouble() / (sa.size + sb.size - inter)
    }

    // Quick summary used for "summarize this PDF" style chat prompts.
    private fun rankByKeywords(extra: List<String>): List<Sent> {
        val n = sentences.size
        if (n == 0) return emptyList()
        val freq = HashMap<String, Int>()
        for (s in sentences) for ((t, c) in s.tf) freq[t] = (freq[t] ?: 0) + c
        val scores = DoubleArray(n)
        for ((i, s) in sentences.withIndex()) {
            var sc = 0.0
            for ((t, c) in s.tf) sc += (1.0 + ln(c.toDouble())) * (freq[t] ?: 0) * 0.01 * (idf[t] ?: 0.0)
            sc /= sqrt(max(4, s.tokens.size).toDouble())
            if (s.page == 0 && i < 6) sc *= 1.25
            scores[i] = sc
        }
        val picked = ArrayList<Int>()
        for (round in 0 until 3) {
            var bi = -1
            var bs = -1.0
            for (i in 0 until n) {
                if (i in picked) continue
                var sc = scores[i]
                for (j in picked) if (abs(i - j) <= 2 || overlapRatio(sentences[i], sentences[j]) > 0.5) sc *= 0.25
                if (sc > bs) { bs = sc; bi = i }
            }
            if (bi >= 0) picked.add(bi)
        }
        picked.sort()
        return picked.map { sentences[it] }
    }
}

/* ============================== Compare PDFs ============================== */

enum class DiffKind { SAME, ADDED, REMOVED, CHANGED }

data class DiffLine(val kind: DiffKind, val text: String, val other: String? = null)

data class CompareResult(
    val leftPages: Int,
    val rightPages: Int,
    val added: Int,
    val removed: Int,
    val changed: Int,
    val unchanged: Int,
    val lines: List<DiffLine>,
) {
    val changeRatio: Float get() {
        val total = added + removed + changed + unchanged
        return if (total == 0) 0f else (added + removed + changed).toFloat() / total
    }
    val identical: Boolean get() = added == 0 && removed == 0 && changed == 0 && leftPages == rightPages
    val headline: String
        get() = if (identical) "No differences found" else "${changed + added + removed} difference(s): +$added added, -$removed removed, ~$changed changed"
}

object CompareEngine {

    private fun normLines(pages: List<String>): List<String> {
        val out = ArrayList<String>()
        for (p in pages) {
            for (raw in p.replace("\r\n", "\n").split('\n')) {
                val l = raw.replace(Regex("\\s+"), " ").trim()
                if (l.isNotEmpty()) out.add(l)
                if (out.size >= 6000) return out
            }
        }
        return out
    }

    fun compare(leftPages: List<String>, rightPages: List<String>, maxLines: Int = 400): CompareResult {
        val a = normLines(leftPages)
        val b = normLines(rightPages)
        val lines = diff(a, b, maxLines)
        var added = 0; var removed = 0; var changed = 0; var same = 0
        for (l in diff(a, b, Int.MAX_VALUE)) {
            when (l.kind) {
                DiffKind.ADDED -> added++
                DiffKind.REMOVED -> removed++
                DiffKind.CHANGED -> changed++
                DiffKind.SAME -> same++
            }
        }
        return CompareResult(leftPages.size, rightPages.size, added, removed, changed, same, lines)
    }

    fun diff(a: List<String>, b: List<String>, maxLines: Int): List<DiffLine> {
        val n = a.size
        val m = b.size
        if (n.toLong() * m.toLong() > 6_000_000L) {
            // Fallback: hash based set diff, still deterministic.
            val bSet = b.toHashSet()
            val aSet = a.toHashSet()
            val out = ArrayList<DiffLine>()
            for (l in a) if (l !in bSet) out.add(DiffLine(DiffKind.REMOVED, l))
            for (l in b) if (l !in aSet) out.add(DiffLine(DiffKind.ADDED, l))
            if (out.isEmpty()) out.add(DiffLine(DiffKind.SAME, "No textual differences detected"))
            return out.take(maxLines)
        }
        // LCS DP (rows as IntArray)
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            val row = dp[i]
            val next = dp[i + 1]
            val ai = a[i]
            for (j in m - 1 downTo 0) {
                row[j] = if (ai == b[j]) next[j + 1] + 1 else max(next[j], row[j + 1])
            }
        }
        val raw = ArrayList<DiffLine>()
        var i = 0
        var j = 0
        val similarThreshold = 0.55
        while (i < n && j < m) {
            if (a[i] == b[j]) {
                raw.add(DiffLine(DiffKind.SAME, a[i]))
                i++; j++
            } else {
                // Check replacement: look ahead for matching lines within a small window.
                val removedRun = ArrayList<String>()
                val addedRun = ArrayList<String>()
                // Decide to emit a remove or add by walking DP backtrack.
                if (dp[i + 1][j] >= dp[i][j + 1]) {
                    removedRun.add(a[i]); i++
                } else {
                    addedRun.add(b[j]); j++
                }
                // Collect unbalanced runs to pair changed lines.
                while (removedRun.size + addedRun.size < 40) {
                    if (i < n && j < m && a[i] == b[j]) break
                    val canRemove = i < n && (j >= m || dp[i + 1][j] >= dp[i][j + 1])
                    val canAdd = j < m && (i >= n || dp[i][j + 1] > dp[i + 1][j])
                    if (canRemove && i < n) { removedRun.add(a[i]); i++ }
                    else if (canAdd && j < m) { addedRun.add(b[j]); j++ }
                    else if (i < n) { removedRun.add(a[i]); i++ }
                    else if (j < m) { addedRun.add(b[j]); j++ }
                    else break
                    if (removedRun.isNotEmpty() && addedRun.isNotEmpty() && i < n && j < m && a[i] == b[j]) break
                    if (removedRun.size + addedRun.size >= 40) break
                }
                // Pair removed & added lines as CHANGED when they are similar enough.
                val usedAdded = BooleanArray(addedRun.size)
                for (r in removedRun) {
                    var bestIdx = -1
                    var bestSim = 0.0
                    for ((idx, ad) in addedRun.withIndex()) {
                        if (usedAdded[idx]) continue
                        val sim = similarity(r, ad)
                        if (sim > bestSim) { bestSim = sim; bestIdx = idx }
                    }
                    if (bestIdx >= 0 && bestSim >= similarThreshold) {
                        usedAdded[bestIdx] = true
                        raw.add(DiffLine(DiffKind.CHANGED, r, addedRun[bestIdx]))
                    } else {
                        raw.add(DiffLine(DiffKind.REMOVED, r))
                    }
                }
                for ((idx, ad) in addedRun.withIndex()) if (!usedAdded[idx]) raw.add(DiffLine(DiffKind.ADDED, ad))
            }
        }
        while (i < n) raw.add(DiffLine(DiffKind.REMOVED, a[i++]))
        while (j < m) raw.add(DiffLine(DiffKind.ADDED, b[j++]))

        if (raw.size <= maxLines) return raw
        // Keep changes first (with a little surrounding context), then summary.
        val keep = ArrayList<DiffLine>()
        var budget = maxLines
        var k = 0
        while (k < raw.size && budget > 0) {
            if (raw[k].kind != DiffKind.SAME) {
                // include preceding context
                var start = k
                while (start > 0 && start > k - 1 && raw[start - 1].kind == DiffKind.SAME) start--
                for (t in start..k) {
                    if (budget <= 0) break
                    val line = raw[t]
                    if (keep.lastOrNull() != line) { keep.add(line); budget-- }
                }
            }
            k++
        }
        return keep
    }

    // Character-bigram Dice similarity (works across languages and avoids word tokenizers).
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val ga = a.lowercase().replace(Regex("\\s+"), " ")
        val gb = b.lowercase().replace(Regex("\\s+"), " ")
        if (ga.length < 2 || gb.length < 2) return if (ga == gb) 1.0 else 0.0
        val ma = HashMap<String, Int>()
        for (i in 0 until ga.length - 1) {
            val g = ga.substring(i, i + 2)
            ma[g] = (ma[g] ?: 0) + 1
        }
        var matches = 0
        for (i in 0 until gb.length - 1) {
            val g = gb.substring(i, i + 2)
            val c = ma[g] ?: 0
            if (c > 0) { matches++; ma[g] = c - 1 }
        }
        return 2.0 * matches / ((ga.length - 1) + (gb.length - 1))
    }

    fun toText(result: CompareResult): String {
        val sb = StringBuilder()
        sb.append("FreePdfTool · PDF comparison\n")
        sb.append("A: ${result.leftPages} page(s) · B: ${result.rightPages} page(s)\n")
        sb.append(result.headline).append('\n')
        sb.append("Similarity: ${"%.1f".format(java.util.Locale.US, (1f - result.changeRatio) * 100f)}%\n\n")
        for (l in result.lines) {
            when (l.kind) {
                DiffKind.SAME -> sb.append("  ").append(l.text)
                DiffKind.ADDED -> sb.append("+ ").append(l.text)
                DiffKind.REMOVED -> sb.append("- ").append(l.text)
                DiffKind.CHANGED -> sb.append("~ ").append(l.text).append("\n      → ").append(l.other ?: "")
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun toBlocks(result: CompareResult, nameA: String = "A", nameB: String = "B"): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        blocks.add(DocBlock.Heading(1, "PDF Comparison"))
        blocks.add(DocBlock.Paragraph("A: $nameA (${result.leftPages} pages) · B: $nameB (${result.rightPages} pages)"))
        blocks.add(DocBlock.Paragraph("${result.headline} · Similarity ${"%.1f".format(java.util.Locale.US, (1f - result.changeRatio) * 100f)}%"))
        blocks.add(DocBlock.Rule)
        val rows = ArrayList<List<FlowCell>>()
        rows.add(listOf(FlowCell("Change"), FlowCell("Document A"), FlowCell("Document B")))
        for (l in result.lines.take(180)) {
            when (l.kind) {
                DiffKind.SAME -> {}
                DiffKind.ADDED -> rows.add(listOf(FlowCell("+ Added", bold = true), FlowCell(""), FlowCell(l.text)))
                DiffKind.REMOVED -> rows.add(listOf(FlowCell("- Removed", bold = true), FlowCell(l.text), FlowCell("")))
                DiffKind.CHANGED -> rows.add(listOf(FlowCell("~ Changed", bold = true), FlowCell(l.text), FlowCell(l.other.orEmpty())))
            }
        }
        if (rows.size > 1) {
            blocks.add(DocBlock.TableBlock(rows, fontSize = 8.6f))
        } else {
            blocks.add(DocBlock.Paragraph("No changed lines were found."))
        }
        return blocks
    }
}
