package com.folio.app.core.pdf

import java.io.File

/**
 * PDFium takes a page out of a PDF's page list, but not everything that came with it: the page itself when a link leads
 * to it, what was typed into its form fields, its chapter title, its text for screen readers, and pictures from a list
 * that all pages share. Someone who removes a page before sending a PDF must be able to count on it being gone. This
 * finds those leftovers, so that they can be blanked; PDFium then drops whatever nothing refers to when it saves the
 * file once more.
 *
 * Works only on files PDFium has just written ([PdfObjects]).
 */
internal object PdfLeftovers {
    data class Cut(val number: Int, val id: Int)

    /** [unchecked] when a page is packed in a way Folio can't read, so pictures it shares were all left in. */
    class Found(val cuts: Set<Cut>, val unchecked: Boolean)

    fun isEncrypted(pdf: File): Boolean = PdfObjects(pdf).use { it.trailer["Encrypt"] != null }

    /** [pdf] must not be encrypted. [alive] is called now and then, and may throw to stop. The cuts also fit an encrypted copy saved from the same open document. */
    fun find(pdf: File, alive: () -> Unit = {}): Found = PdfObjects(pdf).use { Finder(it, alive).run() }

    fun blank(pdf: File, cuts: Set<Cut>) = PdfObjects(pdf, writable = true).use { objects -> cuts.forEach { objects.blank(it.number, it.id) } }
}

private class Finder(private val objects: PdfObjects, private val alive: () -> Unit) {
    private val cuts = LinkedHashSet<PdfLeftovers.Cut>()
    private var unchecked = false

    private class Page(val number: Int, val dict: PdfDict, val resources: PdfObjects.Found?)

    fun run(): PdfLeftovers.Found {
        val catalog = objects.resolve(objects.trailer["Root"])?.takeIf { it.value is PdfDict } ?: throw java.io.IOException("no catalog")
        val root = catalog.value as PdfDict
        for ((key, value) in root.entries) if (key !in CATALOG) cut(catalog.number, value)
        val pages = pages(root["Pages"])
        fields(objects.resolve(root["AcroForm"], catalog.number), pages)
        resources(objects.resolve(root["AcroForm"], catalog.number), pages)
        layers(objects.resolve(root["OCProperties"], catalog.number))
        leads(catalog, pages.mapTo(HashSet()) { it.number })
        return PdfLeftovers.Found(cuts, unchecked)
    }

    private fun cut(number: Int, value: PdfValue) { cuts += PdfLeftovers.Cut(number, value.id) }

    private fun dict(found: PdfObjects.Found?): PdfDict? = found?.value as? PdfDict

    private fun pages(top: PdfValue?): List<Page> {
        val pages = ArrayList<Page>()
        val seen = HashSet<Int>()
        val left = ArrayDeque<Pair<PdfValue, PdfObjects.Found?>>()
        left += (top ?: return pages) to null
        while (left.isNotEmpty()) {
            val (value, inherited) = left.removeLast()
            val found = objects.resolve(value) ?: continue
            val node = dict(found) ?: continue
            if (!seen.add(found.number)) continue
            val resources = objects.resolve(node["Resources"], found.number) ?: inherited
            val kids = (objects.resolve(node["Kids"], found.number)?.value as? PdfArray)?.items
            if (kids != null) kids.forEach { left += it to resources } else pages += Page(found.number, node, resources)
        }
        return pages
    }

    /**
     * Cuts everything that leads to a page that isn't in the document any more, such as a link to it. Depending on its
     * version, PDFium leaves such a page whole, and one link would keep all of it in the file. Comes last, because it
     * must not follow what is cut already.
     */
    private fun leads(catalog: PdfObjects.Found, staying: Set<Int>) {
        val seen = hashSetOf(catalog.number)
        val left = ArrayDeque(listOf(catalog))
        fun gone(value: PdfValue): Boolean =
            value is PdfRef && value.number !in staying && (objects[value.number]?.value as? PdfDict)?.get("Type").name == "Page"
        fun look(number: Int, value: PdfValue) {
            if (PdfLeftovers.Cut(number, value.id) in cuts) return
            when (value) {
                is PdfRef -> if (gone(value)) cut(number, value) else if (seen.add(value.number)) objects[value.number]?.let { left += PdfObjects.Found(value.number, it.value) }
                is PdfArray -> value.items.forEach { look(number, it) }
                // A place in the document is written as a list that starts with the page: without the page, all of it goes.
                is PdfDict -> for (v in value.entries.values) if (v is PdfArray && v.items.firstOrNull()?.let(::gone) == true && v.items.getOrNull(1) is PdfToken) cut(number, v) else look(number, v)
                is PdfToken -> Unit
            }
        }
        while (left.isNotEmpty()) left.removeLast().let { alive(); look(it.number, it.value) }
    }

    // Form fields. A field is kept when a box for it is on a page that stays.

    private val kept = HashSet<Int>()
    private val decided = HashMap<Int, Boolean>()

    private fun fields(form: PdfObjects.Found?, pages: List<Page>) {
        for (page in pages) (objects.resolve(page.dict["Annots"])?.value as? PdfArray)?.items?.forEach { if (it is PdfRef) kept += it.number }
        dict(form)?.let { f ->
            for (key in FORM_COPIES) f[key]?.let { cut(form!!.number, it) }
            val list = objects.resolve(f["Fields"], form!!.number)
            (list?.value as? PdfArray)?.items?.forEach { if (it !is PdfRef || !staying(it.number, 0)) cut(list.number, it) }
        }
        // Boxes also lead to their field, and from there to its boxes on other pages, even when the form doesn't list it.
        for (number in kept) {
            var top = number
            repeat(MAX_FIELD_DEPTH) { (objects[top]?.value as? PdfDict)?.takeIf { it["Subtype"].name != "Popup" }?.get("Parent")?.let { if (it is PdfRef) top = it.number } }
            if (top != number) staying(top, 0)
        }
    }

    private fun staying(number: Int, depth: Int): Boolean {
        decided[number]?.let { return it }
        decided[number] = number in kept
        if (depth > MAX_FIELD_DEPTH) return number in kept
        val kids = objects.resolve((objects[number]?.value as? PdfDict)?.get("Kids"), number)
        var any = number in kept
        (kids?.value as? PdfArray)?.items?.forEach { if (it is PdfRef && staying(it.number, depth + 1)) any = true else cut(kids.number, it) }
        decided[number] = any
        return any
    }

    // Pictures, fonts, masks and the like. A list of them may be shared by all pages; entries no remaining page names are cut.

    private class Shared(val number: Int, val dict: PdfDict) { val used = HashSet<String>() }

    private val shared = HashMap<PdfLeftovers.Cut, Shared>()
    private val names = HashMap<Int, Set<String>?>()
    private val visited = HashSet<Triple<Int, Int, Int>>()
    private val drawn = HashSet<Triple<Int, Int, Int>>()
    private val left = ArrayDeque<() -> Unit>() // instead of recursion, which long chains could overflow
    private var onPage: PdfObjects.Found? = null // the resources of the page being looked at

    private fun resources(form: PdfObjects.Found?, pages: List<Page>) {
        for (page in pages) {
            alive()
            onPage = page.resources
            lists(page.resources)
            val contents = objects.resolve(page.dict["Contents"], page.number)
            val streams = when (val v = contents?.value) {
                null -> emptyList()
                is PdfArray -> v.items.mapNotNull { (it as? PdfRef)?.number }
                else -> listOf(contents.number)
            }
            streams.forEach { draw(it, page.resources) }
            page.resources?.let { visit(it.number, it.value, it) }
            for ((key, value) in page.dict.entries) if (key !in ELSEWHERE && key != "Contents" && key != "Resources") visit(page.number, value, page.resources)
            while (left.isNotEmpty()) left.removeLast()()
        }
        // The form's own fonts are for typing into its fields; no page names them.
        onPage = null
        lists(objects.resolve(dict(form)?.get("DR"), form?.number ?: 0)).forEach { it.used += it.dict.entries.keys }
        for (list in shared.values) for ((name, value) in list.dict.entries) {
            if (name !in list.used && !name.startsWith("Default")) cut(list.number, value) // a page uses its default colours without naming them
        }
    }

    /** The lists a drawing with [resources] looks names up in. For a kind its own resources lack, PDFium uses the page's. */
    private fun lists(resources: PdfObjects.Found?): List<Shared> = LISTS.mapNotNull { key ->
        val from = if (dict(resources)?.get(key) != null) resources else onPage
        val found = objects.resolve(dict(from)?.get(key), from?.number ?: 0)
        dict(found)?.let { shared.getOrPut(PdfLeftovers.Cut(found!!.number, it.id)) { Shared(found.number, it) } }
    }

    private fun place(number: Int, resources: PdfObjects.Found?) = Triple(number, resources?.number ?: 0, onPage?.number ?: 0)

    /** Notes everything stream [number] names, and goes on to what those names stand for. */
    private fun draw(number: Int, resources: PdfObjects.Found?) {
        if (!drawn.add(place(number, resources))) return
        val lists = lists(resources)
        if (lists.isEmpty()) return
        // Every name counts, whatever it is for: keeping too much is safe, cutting too much is not.
        val names = names.getOrPut(number) {
            alive()
            objects.content(number)?.let { text -> NAME.findAll(text).mapTo(HashSet()) { PdfParser.name(it.value) } }
        }
        if (names == null && objects[number]?.streamAt != null && lists.any { it.dict.entries.size > 1 }) unchecked = true
        for (list in lists) for ((name, value) in list.dict.entries) {
            if (names != null && name !in names) continue
            list.used += name
            left += { visit(list.number, value, resources) }
        }
    }

    /** Looks in [value], of object [number], for more streams that draw. [resources] are for those without their own. */
    private fun visit(number: Int, value: PdfValue, resources: PdfObjects.Found?) {
        when (value) {
            is PdfRef -> {
                if (!visited.add(place(value.number, resources))) return
                val entry = objects[value.number] ?: return
                val dict = entry.value as? PdfDict
                val own = objects.resolve(dict?.get("Resources"), value.number) ?: resources
                val type = dict?.get("Subtype").name
                if (entry.streamAt != null && (type == "Form" || dict?.get("PatternType") != null)) draw(value.number, own)
                if (type == "Type3") dict(objects.resolve(dict!!["CharProcs"], value.number))?.entries?.values?.forEach { if (it is PdfRef) draw(it.number, own) }
                left += { visit(value.number, entry.value, own) }
            }
            is PdfArray -> value.items.forEach { visit(number, it, resources) }
            is PdfDict -> for ((key, v) in value.entries) if (key !in ELSEWHERE && key !in LISTS) visit(number, v, resources)
            is PdfToken -> Unit
        }
    }

    /** Layers that only removed pages used: their names say what was on them. */
    private fun layers(found: PdfObjects.Found?) {
        val reached = visited.mapTo(HashSet()) { it.first }
        fun look(number: Int, value: PdfValue, depth: Int) {
            when (value) {
                is PdfRef -> {
                    val entry = objects[value.number]?.value ?: return
                    if ((entry as? PdfDict)?.get("Type").name == "OCG") { if (value.number !in reached) cut(number, value) }
                    else if (depth < MAX_FIELD_DEPTH) look(value.number, entry, depth + 1)
                }
                is PdfArray -> value.items.forEach { look(number, it, depth) }
                is PdfDict -> value.entries.values.forEach { look(number, it, depth) }
                is PdfToken -> Unit
            }
        }
        found?.let { look(it.number, it.value, 0) }
    }

    private val PdfValue?.name: String? get() = (objects.resolve(this)?.value as? PdfToken)?.text?.let(PdfParser::name)

    private companion object {
        const val MAX_FIELD_DEPTH = 32
        /**
         * What a document says about itself that still holds with fewer pages. Chapters, named places, tags, attachments
         * and a preview in the metadata don't.
         */
        val CATALOG = setOf("Type", "Pages", "Version", "Extensions", "Lang", "ViewerPreferences", "PageLayout", "OCProperties", "OutputIntents", "AcroForm")
        /** A second copy of every field's content, and an order that names them all. */
        val FORM_COPIES = setOf("XFA", "CO")
        val LISTS = setOf("XObject", "Pattern", "Font", "ExtGState", "ColorSpace", "Shading", "Properties")
        /** Leads away from the page. */
        val ELSEWHERE = setOf("Parent", "P", "Dest", "A", "AA", "Popup", "IRT", "B")
        val NAME = Regex("/[^\\x00\\t\\n\\x0c\\r ()<>\\[\\]{}/%]+")
    }
}
