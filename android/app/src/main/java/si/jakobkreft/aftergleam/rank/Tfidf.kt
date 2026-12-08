package si.jakobkreft.aftergleam.rank

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Sparse TF-IDF vectoriser, unigrams and bigrams, sublinear term frequency.
 *
 * There is deliberately no neural embedder here. Measured on a real 38-paper library with
 * leave-one-out, TF-IDF placed 21 of 24 held-out cs.CV papers in the top ten of 301
 * candidates (hit@10 0.875) against 19 of 24 for a quantised MiniLM. The difference is not
 * statistically resolved at that sample size, so the cheaper model wins: no model download,
 * no native libraries, and a vocabulary that can be shown to the user as plain words.
 */
class Tfidf(
    private val minDf: Int = 2,
    private val maxDfRatio: Float = 0.5f,
    private val maxFeatures: Int = 40_000,
) {
    /** term -> feature index */
    private val vocab = HashMap<String, Int>()

    /**
     * feature index -> term, built once at fit time.
     *
     * This used to be a linear scan of the vocabulary. It is called three times per candidate
     * to build the "why" chip, so on a four hundred paper digest with a forty thousand word
     * vocabulary that was tens of millions of comparisons, and it dominated the whole ranking
     * pass.
     */
    private var terms = emptyArray<String>()
    private var idf = FloatArray(0)

    val size: Int get() = vocab.size

    fun fit(docs: List<String>) {
        val df = HashMap<String, Int>()
        for (d in docs) {
            for (t in terms(d).toHashSet()) df[t] = (df[t] ?: 0) + 1
        }
        val maxDf = (docs.size * maxDfRatio).toInt().coerceAtLeast(minDf)
        val kept = df.entries
            .filter { it.value >= minDf && it.value <= maxDf }
            .sortedByDescending { it.value }
            .take(maxFeatures)

        vocab.clear()
        idf = FloatArray(kept.size)
        terms = Array(kept.size) { "" }
        kept.forEachIndexed { i, e ->
            vocab[e.key] = i
            terms[i] = e.key
            // Smoothed idf, matching scikit-learn's default so prototype and app agree.
            idf[i] = (ln((1f + docs.size) / (1f + e.value)) + 1f)
        }
    }

    /** L2-normalised sparse vector over the fitted vocabulary. */
    fun transform(doc: String): SparseVec {
        val counts = HashMap<Int, Float>()
        for (t in terms(doc)) {
            val i = vocab[t] ?: continue
            counts[i] = (counts[i] ?: 0f) + 1f
        }
        if (counts.isEmpty()) return SparseVec.EMPTY

        val idx = counts.keys.toIntArray()
        idx.sort()
        val vals = FloatArray(idx.size)
        var norm = 0f
        for (k in idx.indices) {
            val v = (1f + ln(counts[idx[k]]!!)) * idf[idx[k]]   // sublinear tf
            vals[k] = v
            norm += v * v
        }
        norm = sqrt(norm)
        if (norm > 0f) for (k in vals.indices) vals[k] = vals[k] / norm
        return SparseVec(idx, vals)
    }

    /** Maps a feature index back to its term, for the "why" chip. */
    fun termAt(index: Int): String? = terms.getOrNull(index)

    companion object {
        // Small, deliberately conservative list. Aggressive stopword removal hurts here
        // because words like "not" and "without" carry method meaning in abstracts.
        //
        // What is listed is only the words that carry none at all. Leaving those in gave the
        // classifier features to overfit on and put "them" and "there" in a digest's
        // explanations. Removing them changes no ranking: leave-one-out over a real 38 paper
        // library scored an identical hit@10 with and without, on four seeds, and one seed
        // improved from 36 to 37 of 38.
        private val STOP = setOf(
            "a", "an", "the", "and", "or", "of", "to", "in", "on", "for", "with", "is",
            "are", "was", "were", "be", "been", "by", "that", "this", "these", "those",
            "we", "our", "it", "its", "as", "at", "from", "which", "can", "such", "also",
            "have", "has", "had", "but", "they", "their", "than", "then", "thus", "here",
            "them", "there", "what", "who", "whom", "whose", "how", "why", "all", "into", "over",
            "under", "between", "among", "during", "after", "before", "above", "below",
            "through", "across", "upon", "about", "only", "even", "still", "just", "very",
            "too", "own", "same", "being", "does", "did", "doing", "done", "make", "makes",
            "made", "get", "gets", "got", "let", "lets",
            // Left behind when the tokeniser splits a hyphenated word: "non-linear" becomes
            // "non" and "linear", and "non" reached a card on its own.
            "non", "pre", "post", "sub", "multi", "self", "semi", "inter", "intra",
            "despite", "otherwise", "nevertheless", "nonetheless", "instead", "rather",
            "meanwhile", "beyond", "along", "around", "throughout", "per", "versus",
            "whereas", "hence", "therefore", "whether", "although", "though", "since",
            "because", "while", "when", "where", "furthermore", "moreover", "additionally",
            "respectively", "via", "towards", "toward",
        )

        // arXiv abstracts are LaTeX source and routinely contain markup and project
        // URLs. Left in, they become high-weight features: a real digest produced the
        // explanation "matches textbf, reasoning, tasks", which is both embarrassing and
        // a sign the model is keying on formatting rather than content.
        private val URL_RE = Regex("https?://\\S+|\\bwww\\.\\S+|\\b[a-z0-9-]+\\.(com|org|io|net|github)\\b")
        private val LATEX_CMD_RE = Regex("\\\\[a-zA-Z]+\\*?")
        private val MATH_RE = Regex("\\$[^$]*\\$")

        fun clean(doc: String): String =
            fold(doc.lowercase())
                .replace(URL_RE, " ")
                .replace(MATH_RE, " ")
                .replace(LATEX_CMD_RE, " ")

        /**
         * Accents taken off, so an accented word stays one word.
         *
         * The tokeniser splits on anything outside a-z0-9, and under that rule "saúde" is two
         * fragments of two letters, both thrown away by the length filter: the word vanished
         * from the vector entirely, and with it every Portuguese and Spanish abstract that
         * said it. Folding first keeps "saude", and the same fold on both sides of the
         * comparison means a seed and a paper written in the same language still meet.
         */
        private fun fold(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(DIACRITICS, "")

        private val DIACRITICS = Regex("\\p{Mn}+")

        fun terms(doc: String): List<String> {
            val words = words(clean(doc))
            if (words.size < 2) return words
            val out = ArrayList<String>(words.size * 2)
            out.addAll(words)
            for (i in 0 until words.size - 1) out.add(words[i] + "_" + words[i + 1])
            return out
        }

        /**
         * The two-word terms [doc] really says: as [terms] makes them, but never across the end
         * of a sentence or a clause. The vectoriser's own pairs cross them, which does a ranking
         * no harm and a caption real harm: "video generation. Both experiments" is not about
         * "generation both".
         */
        fun phrases(doc: String): Set<String> {
            val out = HashSet<String>()
            for (clause in CLAUSE_END.split(clean(doc))) {
                val words = words(clause)
                for (i in 0 until words.size - 1) out += words[i] + "_" + words[i + 1]
            }
            return out
        }

        private fun words(text: String): List<String> =
            NOT_A_WORD.split(text).filter { it.length > 2 && it !in STOP && !it.all { c -> c.isDigit() } }

        private val NOT_A_WORD = Regex("[^a-z0-9]+")
        private val CLAUSE_END = Regex("[.,;:!?()\\[\\]]")
    }
}
