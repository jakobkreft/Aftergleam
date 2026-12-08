package si.jakobkreft.aftergleam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import si.jakobkreft.aftergleam.data.CrossrefServers
import si.jakobkreft.aftergleam.data.Paper
import si.jakobkreft.aftergleam.data.Source
import si.jakobkreft.aftergleam.data.Topics
import si.jakobkreft.aftergleam.rank.Tfidf

/**
 * SciELO, which is not a preprint server and does not pretend to be one.
 *
 * It reaches Crossref under a single prefix for both its journals and SciELO Preprints, and
 * the two differ in every way that matters here: an article has no posted date but does have a
 * PDF link, and a preprint has neither. A single request brings both, so the seams are the
 * record's type, the date's field name, and the fact that an article published in Portuguese
 * and English arrives twice under DOIs that differ by two letters.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScieloTest {

    /** A Crossref record, shaped the way its works route returns it with our selection. */
    private fun record(
        doi: String = "10.1590/s0103-733120263602544pt",
        type: String = "journal-article",
        title: String = "Caminhadas verdes no ensino superior",
        abstract: String = "<jats:p>RESUMO Este artigo analisa a promoção da saúde.</jats:p>",
        created: String? = "[2026, 12, 4]",
        published: String = "[2026]",
    ) = JSONObject(
        """{"DOI": "$doi", "type": "$type",
            "title": ["$title"],
            "abstract": "$abstract",
            "author": [{"given": "Dmitri", "family": "Fernandes"}],
            ${created?.let { "\"created\": {\"date-parts\": [$it]}," } ?: ""}
            "published": {"date-parts": [$published]}}"""
    )

    private fun parse(o: JSONObject): Paper? = CrossrefServers.parse(o, CrossrefServers.SCIELO)

    @Test
    fun `an article becomes a SciELO paper with the deposit date`() {
        val p = parse(record())!!
        assertEquals(Source.SCIELO, p.source)
        assertEquals("10.1590/s0103-733120263602544pt", p.id)
        assertEquals("SciELO", p.sourceLabel)
        // "published" carries the year alone in these records, so a date taken from it would
        // have filed every December article under the first of January.
        assertEquals("2026-12-04", p.published)
        assertEquals(listOf("articles"), p.displayCategories)
        assertEquals("https://doi.org/10.1590/s0103-733120263602544pt", p.absUrl)
        assertTrue(p.readableInApp)
    }

    @Test
    fun `an abstract's own heading does not become the first word of the card`() {
        // SciELO writes RESUMO inside the paragraph rather than in a title element, so the
        // heading that bioRxiv strips did not catch it and every card opened with a shout.
        assertEquals(
            "Este artigo analisa a promoção da saúde.",
            parse(record())!!.abstract,
        )
        assertEquals(
            "Este artículo analiza la salud.",
            CrossrefServers.stripJats("<jats:p>RESUMEN Este artículo analiza la salud.</jats:p>"),
        )
    }

    @Test
    fun `a SciELO preprint says where it is read, because Crossref knows no PDF`() {
        val p = parse(
            record(
                doi = "10.1590/scielopreprints.19111",
                type = "posted-content",
                title = "MÉTODO E REVOLUÇÃO",
                abstract = "<jats:p>O artigo discute a sociologia de Alfred Sohn-Rethel.</jats:p>",
            )
        )!!
        assertEquals(listOf("preprints"), p.displayCategories)
        // The file's address is a number preprints.scielo.org assigns, so the app would be
        // offering a download button that always failed.
        assertFalse(p.readableInApp)
        assertEquals("https://doi.org/10.1590/scielopreprints.19111", p.absUrl)
    }

    @Test
    fun `one paper published in two languages is one card, and it is the Portuguese one`() {
        val pt = parse(record(doi = "10.1590/s0103-733120263602544pt"))!!
        val en = parse(
            record(
                doi = "10.1590/s0103-733120263602544en",
                title = "Green walks in higher education",
            )
        )!!
        val one = CrossrefServers.portugueseFirst(listOf(en, pt))
        assertEquals(1, one.size)
        assertEquals(pt.id, one.single().id)
        assertEquals("Caminhadas verdes no ensino superior", one.single().title)
    }

    @Test
    fun `a DOI that merely ends in a language is not folded into its neighbour`() {
        // The fold has to be a language ending and nothing else: "scielopreprints.19111" ends
        // in a digit, and two unrelated records must never be merged because of a coincidence.
        val a = parse(record(doi = "10.1590/scielopreprints.19111", type = "posted-content"))!!
        val b = parse(record(doi = "10.1590/scielopreprints.19112", type = "posted-content"))!!
        assertEquals(2, CrossrefServers.portugueseFirst(listOf(a, b)).size)
        assertEquals("10.1590/s0103-733120263602544",
            CrossrefServers.withoutLanguage("10.1590/s0103-733120263602544en"))
        // The dot form is SciELO's other spelling of the same ending.
        assertEquals("10.1590/1678-49442026v32n2e2026021",
            CrossrefServers.withoutLanguage("10.1590/1678-49442026v32n2e2026021.pt"))
    }

    @Test
    fun `the PDF link is taken over https, because the app refuses plain http`() {
        val o = JSONObject(
            """{"link": [{"URL": "http://www.scielo.br/scielo.php?script=sci_pdf&pid=S0101",
                          "content-type": "application/pdf"}]}"""
        )
        assertEquals(
            "https://www.scielo.br/scielo.php?script=sci_pdf&pid=S0101",
            CrossrefServers.pdfLinkIn(o),
        )
        // Everything already on https is left exactly as it was.
        val https = JSONObject(
            """{"link": [{"URL": "https://eartharxiv.org/object/1/download/2/",
                          "content-type": "application/pdf"}]}"""
        )
        assertEquals("https://eartharxiv.org/object/1/download/2/", CrossrefServers.pdfLinkIn(https))
    }

    @Test
    fun `a record with no date of its own is dropped, not dated January first`() {
        // "published" carries the year alone in these records. Falling back to it would have
        // filed every December article on the first of January, and a digest would call a
        // year-old paper new for eleven months.
        val o = JSONObject(
            """{"DOI": "10.1590/s0103-733120263602544pt", "type": "journal-article",
                "title": ["Caminhadas verdes"], "abstract": "<jats:p>Um resumo.</jats:p>",
                "published": {"date-parts": [[2026]]}}"""
        )
        assertNull(CrossrefServers.parse(o, CrossrefServers.SCIELO))
    }

    @Test
    fun `every SciELO topic subscribes to both kinds of record`() {
        val topics = Topics.FIELDS.flatMap { it.topics }.filter { it.source == Source.SCIELO }
        assertTrue("SciELO needs a picker of its own", topics.size >= 10)
        for (t in topics) {
            assertEquals(
                "topic ${t.key} would fetch only half of SciELO",
                setOf("scielo:articles", "scielo:preprints"),
                t.qualified.toSet(),
            )
        }
        // One pool, one category per kind: the seeds are what tells epidemiology from law.
        assertEquals(setOf("articles", "preprints"),
            Topics.categoriesOf(Source.SCIELO, Topics.categoriesFor(topics.map { it.key }.toSet())))
    }

    @Test
    fun `an accent does not take a Portuguese word out of the model`() {
        // The tokeniser splits on anything outside a-z0-9, so "saúde" used to become two
        // fragments of two letters, both discarded: the word was not in the vocabulary at all.
        assertTrue("saude" in Tfidf.terms("Saúde coletiva e epidemiologia"))
        assertTrue("atencao" in Tfidf.terms("atenção primária"))
        // The same fold both ways is what lets a seed find a paper.
        val seed = Tfidf.terms("saúde pública epidemiologia atenção primária").toSet()
        val paper = Tfidf.terms("Epidemiologia da atenção primária no SUS").toSet()
        assertTrue("no shared term between a seed and a paper in the same language",
            seed.intersect(paper).isNotEmpty())
    }
}
