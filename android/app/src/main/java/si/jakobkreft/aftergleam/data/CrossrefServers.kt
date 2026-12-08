package si.jakobkreft.aftergleam.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/**
 * The preprint servers read through Crossref rather than through an API of their own.
 *
 * Each registers every preprint under its own DOI prefix, and Crossref serves the records
 * openly, with abstracts, no key, and a documented courtesy of identifying yourself in the
 * request. Search reaches the other servers the same way, so these add no new party.
 *
 * ChemRxiv because chemistry is the largest field with no home on arXiv, around forty five a
 * day, and its own API sits behind a Cloudflare browser challenge that answers a plain client
 * with a 403. Working around that would mean pretending to be a browser, which is neither
 * honest nor stable. EarthArXiv and EcoEvoRxiv because earth sciences and ecology have little
 * on arXiv either; they left OSF, in 2020 and 2022, for Janeway at the California Digital
 * Library, whose records here are complete, and they post around seven and five a day.
 *
 * The cost of the route is that Crossref carries no subject for these records, so each server
 * arrives as one pool rather than pre-sorted. Every topic of a server therefore subscribes to
 * the same single category, and it is the seed vocabularies that separate organic chemistry
 * from analytical, or hydrology from seismology, which is the same mechanism that already
 * decides what a digest puts first.
 *
 * SciELO, which is the exception to all of the above, is read this way too. It is not a
 * preprint server: it indexes the open-access journals of Latin America, and it runs SciELO
 * Preprints. Both register under one DOI prefix, around sixty records a day on average, in
 * batches rather than by day, so one request serves both the region's articles and its
 * preprints. Three things follow from the journals and are handled here rather than in the
 * app: an article has no posted date at all, which is why the date field belongs to the
 * server; it reaches Crossref once for every language it was published in, which is why its
 * variants are folded before they are shown; and it arrives in a batch, which is why its
 * window is wider than the preprint servers'.
 */
object CrossrefServers {

    /**
     * A server, by the DOI prefix it registers papers under, and the one category every topic
     * of it subscribes to: Crossref has no subject to sort them by at fetch time.
     *
     * @param dateField Crossref's date for this server's records, used both as the fetch
     *   filter and as the date on the card. "posted" is when a preprint was posted; a journal
     *   article has posted no date and its deposit is "created".
     * @param preprintCategory where a server carries both kinds of record, the category its
     *   preprints get instead of [category]; null for the servers that carry only one.
     * @param languageVariants whether a paper reaches Crossref once per language it was
     *   published in, under DOIs that differ only by that language's ending.
     * @param windowDays how far back to ask, where a server's own rhythm makes the shared
     *   window wrong. Null means the caller's.
     * @param newestFirst whether to ask for the newest of the window rather than the default,
     *   which is the oldest.
     */
    class Server(
        val source: String,
        val prefix: String,
        val category: String,
        val dateField: String = "posted",
        val preprintCategory: String? = null,
        val languageVariants: Boolean = false,
        val windowDays: Long? = null,
        val newestFirst: Boolean = false,
    ) {
        /** Everything a topic of this server has to subscribe to, to be fetched at all. */
        val categories: List<String> get() = listOfNotNull(category, preprintCategory)
    }

    val CHEMRXIV = Server(Source.CHEMRXIV, "10.26434", "chemistry")
    val EARTHARXIV = Server(Source.EARTHARXIV, "10.31223", "earth sciences")
    val ECOEVORXIV = Server(Source.ECOEVORXIV, "10.32942", "ecology")

    /** SciELO's journal articles, which the app reads and whose PDF Crossref links to. */
    const val SCIELO_ARTICLES = "articles"

    /**
     * SciELO Preprints, which Crossref holds as posted-content without a PDF link: the file's
     * address is a number its own page assigns, not one the DOI can be turned into. Those
     * papers open on preprints.scielo.org; see [Paper.readableInApp].
     */
    const val SCIELO_PREPRINTS = "preprints"

    val SCIELO = Server(
        source = Source.SCIELO,
        prefix = "10.1590",
        category = SCIELO_ARTICLES,
        dateField = "created",
        preprintCategory = SCIELO_PREPRINTS,
        languageVariants = true,
        // SciELO deposits by batch rather than by day: one day of a measured fortnight
        // brought 178 of 200 records and the four days after it brought three. A three day
        // window opened the morning after a batch would find nothing, which reads as a
        // source with no papers rather than as one that deposits weekly.
        windowDays = 7,
        // Crossref's default order is oldest first, so a window wider than the 300 rows a
        // request may take would spend them on the oldest end and drop what is new.
        newestFirst = true,
    )

    val ALL = listOf(CHEMRXIV, EARTHARXIV, ECOEVORXIV, SCIELO)

    /**
     * Crossref asks that automated clients identify themselves, and rewards it with the
     * faster pool. This is the project's address, not the reader's: nothing about who is
     * using the app goes with it.
     */
    internal const val CONTACT = "user@aftergleam.app"

    suspend fun recent(
        server: Server,
        days: Long = 3,
        max: Int = 300,
        today: LocalDate = LocalDate.now(),
    ): List<Paper> = withContext(Dispatchers.IO) {
        val since = today.minusDays(days).toString()
        val url = "https://api.crossref.org/prefixes/${server.prefix}/works" +
            "?filter=" + enc("from-${server.dateField}-date:$since") +
            "&rows=$max" +
            "&select=" + enc("DOI,title,abstract,author,type,${server.dateField}") +
            (if (server.newestFirst) "&sort=created&order=desc" else "") +
            "&mailto=" + enc(CONTACT)

        val body = get(url)
            ?: throw IOException("${Source.label(server.source)} did not answer")
        val items = runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONObject("message")?.optJSONArray("items")
            ?: return@withContext emptyList()

        val out = (0 until items.length())
            .mapNotNull { items.optJSONObject(it)?.let { o -> parse(o, server) } }
        // A revision of a ChemRxiv preprint gets its own DOI suffixed /v2.
        val latest = CrossrefSearch.latestVersions(out)
        // An article SciELO published in Portuguese and English is two records with one DOI
        // between them and a language on the end. Two cards for one paper, on a digest, is
        // the sort of duplicate a reader reports as a bug; the Portuguese one is kept because
        // a reader of this source reads Portuguese, and its title and abstract are the ones
        // in Portuguese.
        if (server.languageVariants) portugueseFirst(latest) else latest
    }

    /**
     * One paper per language: the Portuguese record where there is one.
     *
     * Only a record whose DOI ends in a language it shares with another is folded, so a
     * preprint whose number happens to end in "es" keeps to itself.
     */
    internal fun portugueseFirst(papers: List<Paper>): List<Paper> {
        val kept = LinkedHashMap<String, Paper>()
        for (p in papers) {
            val key = withoutLanguage(p.id)
            val held = kept[key]
            if (held == null || languageRank(p.id) < languageRank(held.id)) kept[key] = p
        }
        return kept.values.toList()
    }

    private val LANGUAGE_SUFFIX = Regex("(?<=[0-9.])(pt|en|es)$", RegexOption.IGNORE_CASE)

    internal fun withoutLanguage(doi: String): String = doi.replace(LANGUAGE_SUFFIX, "")

    private fun languageRank(doi: String): Int = when {
        doi.endsWith("pt", ignoreCase = true) -> 0
        doi.endsWith("es", ignoreCase = true) -> 1
        else -> 2
    }

    internal fun parse(o: JSONObject, server: Server): Paper? {
        val doi = o.optString("DOI").ifBlank { return null }
        val title = title(o) ?: return null
        val abstract = stripJats(o.optString("abstract")).ifBlank { return null }
        val date = postedDate(o, server.dateField) ?: return null
        val preprint = o.optString("type") == POSTED
        val category = if (preprint) server.preprintCategory ?: server.category else server.category

        return Paper(
            id = doi,
            title = title,
            abstract = abstract,
            authors = authors(o),
            categories = listOf(Source.qualify(server.source, category)),
            published = date,
            updated = date,
            source = server.source,
        )
    }

    /** Crossref's own word for the preprint records of a server that also has articles. */
    private const val POSTED = "posted-content"

    /**
     * Where the PDF of the paper [doi] is, from its record's link. Needed where the address
     * cannot be built from the DOI: Janeway's names the file, which changes with each version,
     * and SciELO's articles are served from a script address that only the record knows.
     */
    suspend fun pdfLink(doi: String): String? = withContext(Dispatchers.IO) {
        get("https://api.crossref.org/works/$doi?mailto=" + enc(CONTACT))
            ?.let { runCatching { JSONObject(it).getJSONObject("message") }.getOrNull() }
            ?.let(::pdfLinkIn)
    }

    internal fun pdfLinkIn(o: JSONObject): String? {
        val links = o.optJSONArray("link") ?: return null
        val url = (0 until links.length()).mapNotNull { links.optJSONObject(it) }
            .firstOrNull { it.optString("content-type") == "application/pdf" }
            ?.optString("URL")?.ifBlank { null }
            ?: return null
        // SciELO still registers its PDF links as plain http. The app refuses cleartext
        // requests outright (usesCleartextTraffic is false), so an http link here is a
        // download that would always fail; the same address over https redirects to the file.
        return if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url
    }

    /**
     * The title, without its markup. Crossref titles are JATS too, and a bioRxiv title read
     * "Plasmid-based CRISPR-Cas9 gene editing in multiple <i>Candida</i> species".
     */
    internal fun title(o: JSONObject): String? =
        stripJats(o.optJSONArray("title")?.optString(0).orEmpty()).ifBlank { null }

    internal fun authors(o: JSONObject): List<String> {
        val authors = mutableListOf<String>()
        val arr = o.optJSONArray("author") ?: return authors
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val name = listOf(a.optString("given"), a.optString("family"))
                .filter { it.isNotBlank() }.joinToString(" ").trim()
            if (name.isNotBlank()) authors += name
        }
        return authors
    }

    /**
     * A record's date as [[2026, 9, 9]] under [field], as date-parts.
     *
     * Falls back to "created", which every record carries: a journal article posted nothing,
     * and asked for its posted date alone it would be dropped as a record without a date.
     */
    internal fun postedDate(o: JSONObject, field: String = "posted"): String? =
        dateIn(o, field) ?: dateIn(o, "created")

    private fun dateIn(o: JSONObject, field: String): String? {
        val parts = o.optJSONObject(field)?.optJSONArray("date-parts")?.optJSONArray(0)
            ?: return null
        if (parts.length() < 1) return null
        val y = parts.optInt(0).takeIf { it > 1900 } ?: return null
        val m = if (parts.length() > 1) parts.optInt(1) else 1
        val d = if (parts.length() > 2) parts.optInt(2) else 1
        return "%04d-%02d-%02d".format(y, m.coerceIn(1, 12), d.coerceIn(1, 31))
    }

    /**
     * Crossref abstracts are JATS XML, not text.
     *
     * Left as-is they reach the ranker as "&lt;jats:p&gt;The quintet-to-singlet ...", and the
     * vectoriser already learned once what happens when markup becomes a feature: a digest
     * explained itself with "matches textbf, reasoning, tasks".
     */
    internal fun stripJats(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            // The abstract's own heading. bioRxiv and medRxiv open every abstract with one, and
            // left in, every card from them began "Abstract The first..." or "ABSTRACT Background".
            .replace(LEADING_TITLE, "")
            // Entities first, tags after. Some deposits escape their own markup, and one SciELO
            // article arrived with "&lt;italic&gt;Edmonton Frail Scale&lt;/italic&gt;": stripped
            // in the other order the tags were not there yet, and the card showed them raw.
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#x2010;", "-")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            // SciELO does not use a title element for it: its abstracts open with the word
            // inside the paragraph itself, "RESUMO Este artigo analisa", which left every
            // Portuguese card starting with a shout.
            .replace(LEADING_HEADING, "")
            .trim()
    }

    private val LEADING_HEADING = Regex(
        "^\\s*(?:resumo|resumen|abstract|summary)\\b[:.]?\\s*",
        RegexOption.IGNORE_CASE,
    )

    private val LEADING_TITLE = Regex(
        "^\\s*<jats:title>\\s*(?:abstract|summary|resumo|resumen)\\s*</jats:title>",
        RegexOption.IGNORE_CASE,
    )

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    internal fun get(url: String): String? =
        Http.get(url, Http.JSON, agent = "${Http.USER_AGENT} mailto:$CONTACT")
}
