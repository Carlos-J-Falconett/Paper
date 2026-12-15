package com.paper.reader.reader.common

import kotlin.math.min

/**
 * Text rules for translator credits, recruitment calls, Discord/Patreon plugs and aggregator
 * banners in EPUBs: short credit chapters at either end of a book, boundary blurbs, and inline
 * Discord links. Comic and PDF pages are no longer scanned.
 */
object PromoPageDetector {

    private const val EPUB_CHAPTER_PROMO_THRESHOLD = 6
    private const val EPUB_BLOCK_PROMO_THRESHOLD = 5
    private const val MAX_EPUB_PROMO_BLOCK_CHARS = 480

    // Tolerates common OCR artifacts like "discord . gg / xyz", "dlscord.gg/xyz", "disc0rd".
    private val DISCORD_STRONG = Regex(
        """(?i)(d[i1l]sc[o0]rd\s*[.,]\s*gg\s*/\s*\S+|d[i1l]sc[o0]rd(?:app)?\s*[.,]\s*com\s*/\s*(?:invite|channels|servers)\s*/\s*\S+|d[i1l]sc[o0]rd\s*[.,]\s*me\s*/\s*\S+|dsc\s*[.,]\s*gg\s*/\s*\S+|\b(?:join|visit|follow|check\s+out|find\s+us\s+on|chat\s+(?:with\s+us\s+)?on)\s+(?:us\s+(?:on|in)\s+)?(?:our\s+|the\s+)?d[i1l]sc[o0]rd\b|\bjoin\s+d[i1l]sc[o0]rd\b|\bour\s+d[i1l]sc[o0]rd\b|\bd[i1l]sc[o0]rd\s+(?:server|community|invite|link|channel)\b|\bd[i1l]sc[o0]rd\s*[:\-–—]\s*\S+|\bon\s+our\s+d[i1l]sc[o0]rd\b)"""
    )
    private val DISCORD_WORD_LOOSE = Regex("""(?i)\bd[i1l]sc[o0]rd\b""")
    private val DISCORD_URL_REGEX = Regex(
        """(?i)(?:https?://)?(?:www\.)?(?:discord\.gg/[a-z0-9\-_]+|discord(?:app)?\.com/(?:invite|channels|servers)/[a-z0-9\-_/]+|discord\.me/[a-z0-9\-_]+|dsc\.gg/[a-z0-9\-_]+)"""
    )
    private val DISCORD_INLINE_CLAUSE_REGEX = Regex(
        """(?i)(?:\(\s*|\[\s*)?(?:(?:join\s+(?:our|the|us\s+on)|follow\s+us\s+on|visit\s+our|check\s+out\s+our)\s+discord(?:\s+server)?(?:\s+(?:at|here|link))?\s*[:\-–—]?\s*|\bdiscord(?:\s+(?:server|invite|link))?\s*[:\-–—]\s*)?(?:https?://)?(?:www\.)?(?:discord\.gg/[a-z0-9\-_]+|discord(?:app)?\.com/(?:invite|channels|servers)/[a-z0-9\-_/]+|discord\.me/[a-z0-9\-_]+|dsc\.gg/[a-z0-9\-_]+)(?:[!?.,;]*)(?:\s*\)|\s*\])?"""
    )
    private val DANGLING_DISCORD_STUB_REGEX = Regex(
        """(?i)^\s*(?:(?:please\s+)?(?:join|visit|follow|check\s+out|come\s+join|click\s+here\s+(?:for|to\s+join))\s+(?:us\s+(?:on|in)\s+)?(?:our\s+|the\s+)?discord(?:\s+(?:server|community|group|channel|link))?(?:\s+(?:at|here|via|on|for\s+updates?|to\s+discuss[^.!?]*))?|\bdiscord(?:\s+(?:server|invite|link))?)\s*[:\-–—.,!?()\[\]|/]*\s*$"""
    )
    private val PUNCTUATION_ONLY_REGEX = Regex("""^[\s\-–—|:;,./()\[\]!?•·*]+$""")

    private val DONATION_STRONG = Regex(
        """(?i)(patreon\s*[.,]\s*com/\S+|\bpatreon\b|ko-?fi\s*[.,]\s*com/\S+|\bko-?fi\b|buymeacoffee\s*[.,]\s*com/\S+|paypal\s*[.,]\s*me/\S+|boosty\s*[.,]\s*to/\S+|tipeee\s*[.,]\s*com/\S+|\bsupport\s+us\s+(?:on|at|via)\s+(?:patreon|ko-?fi|paypal|boosty)\b|\bsupport\s+us\b|\bbecome\s+a\s+(?:patron|member)\b|\bsupport\s+(?:the|our)\s+(?:team|group|translations?|scanlations?|translators?|work)\b|\bbuy\s+us\s+a\s+coffee\b|\bdonate\s+(?:to\s+us|here|via|on|now)\b|\b(?:unlock|read|get)\s+(?:early|advance|bonus)\s+(?:access|chapters?)\b|\bearly\s+access\s+(?:to\s+)?chapters?\b)"""
    )
    private val RECRUIT_STRONG = Regex(
        """(?i)(\bwe(?:'re|\s+are)\s+(?:now\s+)?(?:recruiting|hiring|looking\s+for)\b|\bnow\s+(?:recruiting|hiring)\b|\bstaff\s+(?:wanted|needed|recruitment)\b|\b(?:looking\s+for|in\s+need\s+of|need)\s+(?:more\s+)?(?:staff|translators?|proofreaders?|cleaners?|redrawers?|typesetters?|editors?|raw\s+providers?|qcers?)\b|\bjoin\s+(?:our|the)\s+(?:team|staff|group|crew)\b|\bapply\s+(?:on|via|in|at)\s+(?:our\s+)?d[i1l]sc[o0]rd\b|\brecruitment\b|\bopen\s+positions?\b|\bhelp\s+wanted\b)"""
    )
    private val AGGREGATOR_STRONG = Regex(
        """(?i)(\bread\s+(?:the\s+)?(?:(?:first|latest|newest|more|free|new|next)\s+chapters?|chapters?)\s+(?:(?:first|exclusively|faster|earlier|ahead|free|online)\s+)*(?:at|on)\b|\bread\s+(?:this\s+)?(?:first|exclusively|faster|earlier|ahead|more)\s+(?:at|on)\b|\bread\s+(?:this\s+)?(?:only\s+)?on\s+our\s+(?:site|website)\b|\bupdated\s+first\s+(?:at|on)\b|\bvisit\s+our\s+(?:site|website)\b|\bbookmark\s+our\s+(?:site|website)\b|\bif\s+you(?:'re|\s+are)\s+reading\s+this\s+on\b|\bstolen\s+from\b|\baggregator\s+sites?\b|\bdo\s+not\s+repost\b|\bplease\s+read\s+(?:this\s+)?on\s+our\s+(?:site|website)\b|\bcheck\s+out\s+our\s+(?:other\s+)?(?:series|projects|manhwa|manga|comics?|novels?|website)\b|\bother\s+series\s+(?:by\s+us|from\s+us|we\s+translate)\b|\brecommended\s+series\b|\blike\s+this\s+series\?\b|\bnext\s+chapter\s+(?:is\s+)?available\s+(?:at|on)\b|\bnew\s+chapters?\s+(?:released|posted|uploaded)\s+(?:first|early)\b|\bdisable\s+adblock\b|\b(?:asura\s*scans?|asuracomic|reaper\s*scans?|flame\s*scans?|flame\s*comics?|luminous\s*scans?|leviatan\s*scans?|rizz\s*comic|vortex\s*scans?|hive\s*toons?|hive\s*scans?|demonic\s*scans?|drake\s*scans?|philia\s*scans?|cosmic\s*scans?|night\s*scans?|void\s*scans?|olympus\s*scans?|manga\s*dex|bato\s*\.\s*to|comick\s*\.\s*(?:io|cc)|mangakakalot|mangabuddy|manganato|manganelo|manhuaplus|manhuaus|toonily)\b)"""
    )
    private val CREDIT_HEADER = Regex(
        """(?i)(\bcredits?\s+page\b|(?m)^\s*credits?\s*$|(?m)^\s*staff\s*$|\bbrought\s+to\s+you\s+by\b|\bpresented\s+by\b|\bfan\s+translation\b|\bunofficial\s+translation\b|\btranslated\s*(?:&|and)\s*(?:edited|typeset)\s+by\b|\bscanlated\s+by\b|\bthanks?\s+for\s+reading\b|\bthank\s+you\s+for\s+reading\b|\benjoyed\s+this\s+chapter\b)"""
    )
    // Matches both inline ("TL: Alice", "Translated by Bob") and centered standalone label lines ("TRANSLATOR\nAlice").
    private val SCANLATION_ROLES = listOf(
        Regex("""(?i)(\braw\s*(?:provider|hunter|s\s*[:\-–—])|(?m)^\s*raw\s*(?:provider|hunter|s)?\s*$)"""),
        Regex("""(?i)(\btranslated\s+by\b|\btranslat(?:or|ion)s?\s*[:\-–—]|\b(?:j|k|c)?tl\s*[:\-–—]|(?m)^\s*(?:translator|translation|(?:j|k|c)?tl)\s*$)"""),
        Regex("""(?i)(\bproofread\s+by\b|\bproofread(?:er|ing)s?\s*[:\-–—]|\bpr\s*[:\-–—]|(?m)^\s*(?:proofreader|proofreading|pr)\s*$)"""),
        Regex("""(?i)(\b(?:cleaned|redrawn)\s+by\b|\bclean(?:er|ing)?s?\s*[:\-–—]|\bredraw(?:er|ing)?s?\s*[:\-–—]|\bclrd\s*[:\-–—]|\bclean\s*/\s*redraw\b|(?m)^\s*(?:cleaner|cleaning|redrawer|redrawing|clrd|clean\s*(?:/|&|and)\s*redraw)\s*$)"""),
        Regex("""(?i)(\btypeset\s+by\b|\btypeset(?:ter|ting)?s?\s*[:\-–—]|\bts\s*[:\-–—]|(?m)^\s*(?:typesetter|typesetting|letterer|lettering|ts)\s*$)"""),
        Regex("""(?i)(\bquality\s*check(?:ed\s+by|er\s*[:\-–—]|\s*[:\-–—])|\bqc(?:er)?\s*[:\-–—]|\bedited\s+by\b|\beditor\s*[:\-–—]|(?m)^\s*(?:quality\s*check(?:er)?|qc|editor)\s*$)""")
    )
    private val SCAN_GROUP_WORD = Regex("""(?i)\b(scanlations?|scans|scanlator)\b""")
    private val URL_PATTERN = Regex(
        """(?i)(https?://\S+|www\s*\.\s*[a-z0-9\-]+\s*\.\s*[a-z]{2,}|\b[a-z0-9\-]{3,}\s*\.\s*(?:gg|com|net|org|io|cc|co|xyz|me|to|live|site|info|scans|comics|toons|club|page|tv|moe|fun|app|pro)(?:/\S*)?|linktr\.ee/\S+|carrd\.co/\S+|bit\.ly/\S+|tinyurl\.com/\S+)"""
    )
    private val SOCIAL_PROMO = Regex(
        """(?i)(\bfollow\s+us\s+(?:on|at)\b|twitter\.com/\S+|x\.com/\S+|instagram\.com/\S+|tiktok\.com/\S+|t\.me/\S+|reddit\.com/r/\S+|\bscan\s+(?:the\s+)?qr\b|\bqr\s+code\b|\bclick\s+here\b|\bnotification\s+bell\b|\bget\s+notified\b)"""
    )
    private val SUPPORT_AUTHOR_LEGIT = Regex("""(?i)\bsupport\s+the\s+(?:official|author|mangaka|creator)\b""")

    /**
     * Scores a text snippet for scanlation/translation promo, credit, recruitment, or aggregator
     * banner content. Neutral story dialogue (including incidental words like "discord") scores 0.
     */
    fun scoreText(rawText: String): Int {
        val text = rawText.trim()
        if (text.length < 5) return 0
        var score = 0

        val hasDiscordStrong = DISCORD_STRONG.containsMatchIn(text)
        if (hasDiscordStrong) score += 5
        if (DONATION_STRONG.containsMatchIn(text)) score += 5
        if (RECRUIT_STRONG.containsMatchIn(text)) score += 5
        if (AGGREGATOR_STRONG.containsMatchIn(text)) score += 5
        if (CREDIT_HEADER.containsMatchIn(text)) score += 3
        if (URL_PATTERN.containsMatchIn(text)) score += 3
        if (SOCIAL_PROMO.containsMatchIn(text)) score += 2

        val matchedRoles = SCANLATION_ROLES.count { it.containsMatchIn(text) }
        score += min(matchedRoles * 2, 6)

        // Standalone word "Discord" boosts when paired with ANY other scanlation/promo/URL/QR/credit cue.
        if (!hasDiscordStrong && score >= 2 && DISCORD_WORD_LOOSE.containsMatchIn(text)) score += 3

        // "Scans" / "Scanlation" adds weight when accompanied by another credit/URL/promo cue or Discord.
        if (SCAN_GROUP_WORD.containsMatchIn(text)) {
            if (score > 0 || DISCORD_WORD_LOOSE.containsMatchIn(text)) score += 2
        }

        // Official-release reminder ("Support the official release/author") alone is often on a credits
        // page too, so boosts when other scanlation signals are already present.
        if (score >= 3 && SUPPORT_AUTHOR_LEGIT.containsMatchIn(text)) score += 2

        return score
    }

    /**
     * Evaluates a leading or trailing EPUB text block (paragraph or heading) for translator promos,
     * Discord/Patreon plugs, recruitment calls, or aggregator banners.
     */
    fun isPromoEpubBlock(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 6 || trimmed.length > MAX_EPUB_PROMO_BLOCK_CHARS) return false
        return scoreText(trimmed) >= EPUB_BLOCK_PROMO_THRESHOLD
    }

    private val CHAPTER_HEADING = Regex("""(?i)^(chapter|ch\.?|prologue|epilogue|interlude|part|volume|vol\.?|act)\b""")

    /**
     * Evaluates an entire short boundary EPUB chapter (e.g., a standalone "Credits" or
     * "Join our Discord" spine file at the start or end of a volume).
     */
    fun isPromoEpubChapter(blockTexts: List<String>): Boolean {
        val nonEmpty = blockTexts.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return false
        val totalChars = nonEmpty.sumOf { it.length }
        if (totalChars > 1_800) return false
        val combined = nonEmpty.joinToString("\n")
        if (scoreText(combined) < EPUB_CHAPTER_PROMO_THRESHOLD) return false

        val nonPromoBlocks = nonEmpty.filterNot { isPromoEpubBlock(it) || isLinePromoSignal(it) }
        if (nonPromoBlocks.any { CHAPTER_HEADING.containsMatchIn(it) }) return false

        val nonPromoChars = nonPromoBlocks.sumOf { it.length }
        if (nonPromoBlocks.size > 1 || nonPromoChars >= 60) return false

        val promoChars = totalChars - nonPromoChars
        return promoChars.toFloat() / totalChars.coerceAtLeast(1) >= 0.65f
    }

    /** True if an HTML `<a href="...">` points to a Discord invite, server, or channel link. */
    fun isDiscordHref(href: String?): Boolean {
        val h = href?.trim() ?: return false
        if (h.isEmpty()) return false
        return DISCORD_URL_REGEX.containsMatchIn(h) ||
            Regex("""(?i)^https?://(?:www\.)?(?:discord\.gg|discord\.com|discordapp\.com|discord\.me|dsc\.gg)(?:/|$)""")
                .containsMatchIn(h)
    }

    /** True if plain text contains a Discord invite/server URL. */
    fun containsDiscordLink(text: String): Boolean = DISCORD_URL_REGEX.containsMatchIn(text)

    /** Finds all character ranges in [text] representing inline Discord URLs / Discord link clauses. */
    fun findDiscordRemovalRanges(text: String): List<IntRange> {
        if (!DISCORD_URL_REGEX.containsMatchIn(text)) return emptyList()
        return DISCORD_INLINE_CLAUSE_REGEX.findAll(text).map { it.range }.toList()
    }

    /**
     * True if [text] left behind after removing a Discord link is empty, punctuation-only, or
     * a dangling Discord plug stub (e.g., `"Join our Discord:"` or `"Discord:"`).
     */
    fun isDanglingDiscordStub(text: String): Boolean {
        val t = text.trim()
        return t.isEmpty() || PUNCTUATION_ONLY_REGEX.matches(t) || DANGLING_DISCORD_STUB_REGEX.matches(t)
    }

    private fun isLinePromoSignal(lineText: String): Boolean {
        if (scoreText(lineText) >= 2) return true
        return DISCORD_STRONG.containsMatchIn(lineText) ||
            DISCORD_WORD_LOOSE.containsMatchIn(lineText) ||
            DONATION_STRONG.containsMatchIn(lineText) ||
            RECRUIT_STRONG.containsMatchIn(lineText) ||
            AGGREGATOR_STRONG.containsMatchIn(lineText) ||
            CREDIT_HEADER.containsMatchIn(lineText) ||
            URL_PATTERN.containsMatchIn(lineText) ||
            SOCIAL_PROMO.containsMatchIn(lineText) ||
            SCAN_GROUP_WORD.containsMatchIn(lineText) ||
            SCANLATION_ROLES.any { it.containsMatchIn(lineText) }
    }
}
