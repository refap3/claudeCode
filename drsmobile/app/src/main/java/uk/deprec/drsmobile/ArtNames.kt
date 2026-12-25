package uk.deprec.drsmobile

/** Finds the people a recording is about in its title, leaving out the people who made it (presenters, directors, translators). */
object ArtNames {
    private const val NAME = """\p{Lu}[\p{L}'.\-]+\s+(?:(?:von|van|de)\s+)?\p{Lu}[\p{L}'\-]+"""
    private const val NAMES = """$NAME(?:(?:,|\s+und)\s+$NAME)*"""

    /** Ö1 staff who appear in many titles (≥ 6 credits in the archive), also without a credit phrase around the name. */
    private val PRESENTERS = """
        Renata Schmidtkunz|Michael Kerbler|Johannes Kaup|Brigitte Voykowitsch|Klaus Wienerroither|Sabine Nikolay|Doris Glaser|
        Andreas Felber|Marlene Schnedl|Silvia Lahner|Nikolaus Scholz|Johann Kneihs|Michael Neuhauser|Maria Reininger|Helmut Jasbar|
        Armin Stadler|Herbert Uhlir|Ursula Burkert|Guenter Kaindlstorfer|Tanja Malle|Elke Tschaikner|Thomas Miessgang|Robert Weichinger|
        Anna Masoner|Gerhard Pretting|Edith-Ulla Gasser|Giselher Smekal|Christian Scheib|Renate Burtscher|Winfried Schneider|
        Christian Lerch|Roland Knie|Paul Lohberger|Otto Brusatti|Marlene Nowotny|Bernhard Fellinger|Dorothee Frank|Barbara Zeithammer|
        Sabrina Adlbrecht|Emil Wimmer|Margit Hainzl|Michael Schrott|Peter Lachnit|Irene Suchy|Wolfgang Ritschl|Alexander Bachl|
        Albert Hosp|Christian Bakonyi|Thomas Haunschmid|Rosa Lyon|Bert Breit|Gudrun Hamboeck|Peter Waldenberger|Petra Herczeg|
        Rainer Rosenberg|Gerhard Graml|Peter Huemer|Mirjam Jessa|Birgit Dalheimer|Nikolaus Schauerhuber|Harald Krewer|Ernst Weber|
        Monika Kalcsics|Ursula Baatz|Hanno Settele|Klaus Webhofer|Reinhard Kager|Wolfgang Schlag|Hannes Eichmann|Nadja Kayali|Mercedes Echerer
    """.split('|').map { it.trim() }.flatMap { listOf(it, umlauts(it)) }.distinct()

    private const val CUT = " . "
    private val CREDITS = listOf(
        Regex(PRESENTERS.joinToString("|", "(?:", ")(?!\\p{L})") { Regex.escape(it) }),
        // "Gestaltung: A und B." / "Moderation und Redaktion: C"
        Regex("""\b(?:Gestaltung|Moderation|Redaktion|Regie|Bearbeitung|Pr(?:ae|ä)sentation|Dramaturgie)\b[^:.]{0,30}:\s[^.]*\.?"""),
        // "On stage mit A."
        Regex("""\b(?:On stage|Apropos Musik|Jazztime|Jazznacht|Richtungen|Milestones|In Concert|Quiz)\s+mit\s+$NAMES"""),
        // "A spricht mit B": B is the guest
        Regex("""$NAME\s+(?:spricht|sprach|im Gespr(?:ae|ä)ch|diskutiert)\s+mit\b(?=[^.]*$NAME)"""),
        Regex("""\b(?:[Zz]u Gast bei|[Bb]ei)\s+$NAME(?=\s+(?:ist|sind|diskutier))"""),
        Regex("""\b(?:[Ff]eature|[Ss]endung|[Rr]eportage|[Pp]r(?:ae|ä)sentiert|[Aa]ufgezeichnet|[Dd]okumentiert|[Gg]elesen|[Ii]nterpretiert|(?:[Uu]e|[Üü])bersetzt|Deutsch|\p{L}+ischen)\s+von\s+$NAMES"""),
    )

    /** The title without credits. Empty or without names left → nothing to show but the logo. */
    fun subject(title: String): String =
        CREDITS.fold(title) { t, r -> r.replace(t, CUT) }.replace(Regex("\\s+"), " ").trim(' ', '.', '-', ':', ',')

    private val SEGMENT = Regex("""[:,;()"/!?&+]|\s-\s|(?<=[\p{L}\d]{3})\.\s|\s\.\s""")
    private val LINK = setOf("van", "von", "de", "da", "del", "della", "di", "la", "le", "der", "den", "ter", "bin", "al", "zu", "dos", "du")
    private val NO_START = setOf(
        "der", "die", "das", "des", "dem", "den", "ein", "eine", "im", "in", "am", "an", "auf", "aus", "von", "vom", "mit", "zu", "zum", "zur",
        "und", "ueber", "über", "bei", "fuer", "für", "wie", "was", "wer", "radiokolleg", "hoerspiel", "oe1",
    )

    private fun words(title: String) = subject(title).split(SEGMENT).map { seg ->
        seg.trim().split(' ').map { if (it.length <= 2 || '.' in it.dropLast(1)) it else it.trim('.', '\'') }.filter { it.isNotEmpty() }
    }

    private fun capital(w: String) = w[0].isUpperCase()

    /** Possible full names (2–4 words) in title order, longer ones first at the same position: "Johann Sebastian Bach" before "Sebastian Bach". */
    fun fullNames(title: String): List<String> = words(title).flatMap { w ->
        w.indices.flatMap { i ->
            (4 downTo 2).mapNotNull { n ->
                val part = w.drop(i).take(n)
                if (part.size == n && capital(part.first()) && capital(part.last()) && part.first().lowercase() !in NO_START &&
                    part.all { capital(it) || it in LINK }) part.joinToString(" ") else null
            }
        }
    }.distinct()

    /** Single capitalised words that may be a famous surname ("Kafka", "Schubert"). */
    fun surnames(title: String): List<String> =
        words(title).flatten().filter { capital(it) && it.length > 3 && it.lowercase() !in NO_START }.distinct()

    /** Spellings to try: umlauts and ß restored, capitals normalised, genitive -s dropped. */
    fun spellings(name: String): List<String> {
        val n = name.split(' ').joinToString(" ") { w ->
            if (w.length > 3 && w.all { it.isUpperCase() || it == '-' }) w.split('-').joinToString("-") { p -> p.take(1) + p.drop(1).lowercase() } else w
        }
        return listOf(n, umlauts(n)).flatMap { listOf(it, it.replace("ss", "ß")) }
            .flatMap { if (it.endsWith("s") && !it.endsWith("ss")) listOf(it, it.dropLast(1)) else listOf(it) }.distinct()
    }

    /** "Koehlmeier" → "Köhlmeier", but "Michael", "Samuel", "Bauer" and "Enquist" stay. */
    private fun umlauts(s: String): String = UMLAUT.replace(s) { m ->
        when (m.value) { "ae" -> "ä"; "oe" -> "ö"; "ue" -> "ü"; "Ae" -> "Ä"; "Oe" -> "Ö"; else -> "Ü" }
    }
    private val UMLAUT get() = Regex("""[AO]e|Ue|[ao]e(?!l(?!\p{L}))|(?<![aeqAEQ])ue(?!l(?!\p{L}))""")
}
