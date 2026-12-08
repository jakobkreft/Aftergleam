package si.jakobkreft.aftergleam.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDate

/**
 * Keyword search over every server the app reads except arXiv and IACR ePrint, in one
 * request. ePrint registers no DOIs, so its papers are found once they are on the device.
 *
 * Search used to ask arXiv and nothing else. A reader who follows biology searched for
 * "CRISPR gene editing" and got machine learning papers about CRISPR from cs.LG, while
 * seventeen thousand bioRxiv preprints on the subject were out of reach unless one of them
 * happened to be on the phone already.
 *
 * None of the other servers offers a usable keyword search to an app: bioRxiv's API lists by
 * date and DOI only, ChemRxiv sits behind a browser challenge, and OSF's search is being
 * replaced. Crossref holds all of their records, with abstracts, and the app already reads
 * ChemRxiv, EarthArXiv, EcoEvoRxiv and SciELO through it, so searching it adds no new party.
 * Each server registers its papers under its own DOI prefix, which is how one request covers
 * all of them and nothing else.
 */
object CrossrefSearch {

    /** openRxiv, which holds bioRxiv and medRxiv, old `10.1101` DOIs included. */
    private const val OPENRXIV = "10.64898"

    /** The owner prefix at Crossref of each server, other than openRxiv's two. */
    private val OSF_PREFIXES = mapOf(
        "10.31234" to Source.PSYARXIV,
        "10.31235" to Source.SOCARXIV,
        "10.35542" to Source.EDARXIV,
        "10.31228" to Source.LAWARCHIVE,
    )
    private val PREFIXES = listOf(OPENRXIV) + OSF_PREFIXES.keys + CrossrefServers.ALL.map { it.prefix }

    // `institution`, which would name bioRxiv or medRxiv outright, cannot be selected on this
    // route; the record's link says the same thing.
    private const val FIELDS =
        "DOI,prefix,title,abstract,author,posted,created,group-title,resource,type"

    /** An OSF id as the app stores it: five characters, and the version when there is one. */
    private val OSF_ID = Regex("[a-z0-9]{5}(_v\\d+)?")

    /** @param since only records deposited on or after this day, for a keyword's fetch. */
    suspend fun search(
        query: String,
        rows: Int = 60,
        since: LocalDate? = null,
    ): List<Paper> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        // No type filter: SciELO registers its journal articles under the same prefix as its
        // preprints, and those are papers the reader can search for too. Each record's own
        // prefix and type decide whether it is one, in [parse].
        //
        // A window is "created" rather than "posted" for the same reason: an article has not
        // posted anything, and a record deposited last week is the thing a keyword wants to
        // catch. For a preprint the two are the same day in practice, and the caller filters
        // the results by their published date anyway.
        val filter = PREFIXES.joinToString(",") { "prefix:$it" } +
            (since?.let { ",from-created-date:$it" } ?: "")
        val url = "https://api.crossref.org/works" +
            "?query.bibliographic=" + enc(q) +
            "&filter=" + enc(filter) +
            "&rows=$rows" +
            "&select=" + enc(FIELDS) +
            "&mailto=" + enc(CrossrefServers.CONTACT)
        val body = CrossrefServers.get(url) ?: throw IOException("Crossref did not answer")
        val items = runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONObject("message")?.optJSONArray("items")
            ?: return@withContext emptyList()
        val papers = (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.let { parse(it) }
        }
        // SciELO publishes the same article once per language under one DOI plus an ending,
        // and a search for a term in its abstract would otherwise return two of them.
        CrossrefServers.portugueseFirst(latestVersions(papers))
    }

    /**
     * One entry per preprint. Crossref registers each version of an OSF or ChemRxiv preprint
     * as its own record, and a search for a well-studied subject returned the same paper
     * three times in a row. The order Crossref ranked them in is kept.
     */
    internal fun latestVersions(papers: List<Paper>): List<Paper> {
        val best = LinkedHashMap<String, Paper>()
        for (p in papers) {
            val key = baseId(p.id)
            val held = best[key]
            if (held == null || p.published > held.published) best[key] = p
        }
        return best.values.toList()
    }

    /** The id with any version taken off, so two versions of a paper compare equal. */
    fun baseId(id: String): String =
        id.replace(Regex("(_v\\d+|/v\\d+|(?<=\\d)v\\d+)$"), "")

    internal fun parse(o: JSONObject): Paper? {
        val prefix = o.optString("prefix")
        // A journal article is a paper too, but only SciELO registers them under a prefix this
        // app reads: the others here post preprints and nothing else, and a record of any other
        // kind under their prefix is about a paper rather than the paper itself.
        val posted = o.optString("type") == "posted-content"
        if (!posted && prefix != CrossrefServers.SCIELO.prefix) return null
        return when {
            prefix == OPENRXIV -> openRxiv(o)
            prefix in OSF_PREFIXES -> osf(o, OSF_PREFIXES.getValue(prefix))
            else -> CrossrefServers.ALL.firstOrNull { it.prefix == prefix }
                ?.let { CrossrefServers.parse(o, it) }
        }
    }

    private fun link(o: JSONObject): String =
        o.optJSONObject("resource")?.optJSONObject("primary")?.optString("URL").orEmpty()

    /**
     * bioRxiv and medRxiv. The DOI comes without a version, which the servers resolve to the
     * latest one for both the page and the PDF, so it is used as the id as it stands.
     */
    private fun openRxiv(o: JSONObject): Paper? {
        val doi = o.optString("DOI").ifBlank { return null }
        val server = when {
            "medrxiv.org" in link(o) -> Source.MEDRXIV
            "biorxiv.org" in link(o) -> Source.BIORXIV
            else -> return null
        }
        val title = CrossrefServers.title(o) ?: return null
        val abstract = CrossrefServers.stripJats(o.optString("abstract")).ifBlank { return null }
        val date = CrossrefServers.postedDate(o) ?: return null
        // The subject, in the words bioRxiv's own API uses once lowercased.
        val subject = o.optString("group-title").trim().lowercase().ifBlank { "unclassified" }
        return Paper(
            id = doi,
            title = title,
            abstract = abstract,
            authors = CrossrefServers.authors(o),
            categories = listOf(Source.qualify(server, subject)),
            published = date,
            updated = date,
            source = server,
        )
    }

    /**
     * PsyArXiv, SocArXiv, EdArXiv and Law Archive. The id is OSF's own, taken from the
     * record's link, which is the form the reader's download address is built from.
     *
     * Crossref carries no subject for these, so the paper has none rather than a made-up
     * one; the card shows the server instead.
     */
    private fun osf(o: JSONObject, server: String): Paper? {
        val fromLink = link(o).trimEnd('/').substringAfterLast('/')
        val fromDoi = o.optString("DOI").substringAfterLast('/')
        val guid = listOf(fromLink, fromDoi).map { it.lowercase() }
            .firstOrNull { OSF_ID.matches(it) } ?: return null
        val title = CrossrefServers.title(o) ?: return null
        val abstract = CrossrefServers.stripJats(o.optString("abstract")).ifBlank { return null }
        val date = CrossrefServers.postedDate(o) ?: return null
        return Paper(
            id = "$server:$guid",
            title = title,
            abstract = abstract,
            authors = CrossrefServers.authors(o),
            categories = emptyList(),
            published = date,
            updated = date,
            source = server,
        )
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
