package com.gravityassist.app.memory

import java.text.Normalizer

data class ContactNumber(val number: String, val type: String, val isPrimary: Boolean = false)

data class PhoneContact(
    val id: String,
    val name: String,
    val numbers: List<ContactNumber>,
    val nicknames: List<String> = emptyList()
) {
    /** The number to use when the user doesn't say which: default first, then mobile, then whatever exists. */
    fun bestNumber(): ContactNumber? =
        numbers.firstOrNull { it.isPrimary }
            ?: numbers.firstOrNull { it.type == "mobile" }
            ?: numbers.firstOrNull()
}

/** "When I say [alias], I mean the contact called [contactName]." */
data class ContactAlias(val alias: String, val contactName: String, val contactId: String? = null)

sealed interface ContactMatch {
    /** [learnAlias] is true when the match came from general knowledge (mom = mother) and is worth saving. */
    data class Found(val contact: PhoneContact, val learnAlias: Boolean) : ContactMatch
    data class Ambiguous(val candidates: List<PhoneContact>) : ContactMatch
    data object NotFound : ContactMatch
}

/**
 * Works out who the user means. Tries, in order: what the user has taught Jarvis, the exact contact
 * name or nickname, family words that mean the same thing (mom / mum / mother), then partial names.
 */
object ContactResolver {

    private val FAMILY_WORDS: List<Set<String>> = listOf(
        setOf("mom", "mum", "mother", "mommy", "mummy", "momma", "mama", "mamma", "ma", "mam", "amma", "ammi", "maa", "mami"),
        setOf("dad", "father", "daddy", "papa", "pa", "pop", "pops", "abba", "abbu", "baba", "papi"),
        setOf("grandma", "grandmother", "granny", "gran", "nana", "nan", "grandmom", "grandmum"),
        setOf("grandpa", "grandfather", "granddad", "grandad", "gramps", "grandpop"),
        setOf("brother", "bro"),
        setOf("sister", "sis"),
        setOf("wife", "wifey"),
        setOf("husband", "hubby"),
        setOf("aunt", "auntie", "aunty"),
        setOf("mother in law", "mom in law", "mum in law"),
        setOf("father in law", "dad in law")
    )

    fun normalize(raw: String): String {
        val plain = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace('’', '\'')
        return plain
            .replace(Regex("[^\\p{L}\\p{N}' ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("my ")
            .removeSuffix("'s")
            .trim()
    }

    fun sameFamilyWord(a: String, b: String): Boolean {
        val left = normalize(a)
        val right = normalize(b)
        return FAMILY_WORDS.any { left in it && right in it }
    }

    fun resolve(
        query: String,
        contacts: List<PhoneContact>,
        aliases: List<ContactAlias>
    ): ContactMatch {
        val wanted = normalize(query)
        if (wanted.isEmpty()) return ContactMatch.NotFound

        aliases.firstOrNull { normalize(it.alias) == wanted }?.let { alias ->
            val target = contacts.firstOrNull { it.id == alias.contactId && normalize(it.name) == normalize(alias.contactName) }
                ?: contacts.singleOrNull { normalize(it.name) == normalize(alias.contactName) }
            if (target != null) return ContactMatch.Found(target, learnAlias = false)
        }

        fun namesOf(contact: PhoneContact) = (contact.nicknames + contact.name).map(::normalize)

        pick(contacts.filter { wanted in namesOf(it) }, learnAlias = false)?.let { return it }

        // Whole names only, so "mom" never resolves to a contact called "Jake's Mom".
        FAMILY_WORDS.firstOrNull { wanted in it }?.let { group ->
            pick(contacts.filter { c -> namesOf(c).any { it in group } }, learnAlias = true)?.let { return it }
            // A family word that matches nobody outright is never guessed at, only offered as options.
            val loose = contacts.filter { c -> namesOf(c).any { name -> name.split(' ').any { it in group } } }
            return if (loose.isEmpty()) ContactMatch.NotFound else ContactMatch.Ambiguous(loose.take(MAX_CANDIDATES))
        }

        val wantedWords = wanted.split(' ')
        val byWords = contacts.filter { c ->
            namesOf(c).any { name ->
                val words = name.split(' ')
                wantedWords.all { w -> words.any { it == w } }
            }
        }
        pick(byWords, learnAlias = false)?.let { return it }

        // Speech recognition misspells names, so near misses are offered but never acted on silently.
        val close = contacts.filter { c ->
            namesOf(c).any { name ->
                (name.split(' ') + name).any { word ->
                    word.startsWith(wanted) && wanted.length >= 3 ||
                        wanted.length >= 4 && editDistance(word, wanted) <= if (wanted.length >= 7) 2 else 1
                }
            }
        }
        return if (close.isEmpty()) ContactMatch.NotFound else ContactMatch.Ambiguous(close.take(MAX_CANDIDATES))
    }

    private fun pick(found: List<PhoneContact>, learnAlias: Boolean): ContactMatch? = when (found.size) {
        0 -> null
        1 -> ContactMatch.Found(found.first(), learnAlias)
        else -> ContactMatch.Ambiguous(found.take(MAX_CANDIDATES))
    }

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, substitution)
            }
            previous = current
        }
        return previous[b.length]
    }

    private const val MAX_CANDIDATES = 6
}
