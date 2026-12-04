package org.cipherdeck.android.core

import java.net.URI
import java.util.Locale

/**
 * Process-local holder for the currently unlocked vault so Android system services
 * (AutofillService, CredentialProviderService) can serve credentials without exposing
 * secrets to persistent storage. Cleared immediately on lock.
 */
object VaultSession {
    @Volatile
    var vault: Vault? = null
        private set

    fun update(unlocked: Vault?) {
        vault = unlocked
    }

    fun clear() {
        vault = null
    }

    fun matchLogins(domainOrPkg: String?): List<Card> {
        val v = vault ?: return emptyList()
        val query = domainOrPkg?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val logins = v.activeCards().filter { it.kind.value == CardKind.Login }
        if (query.isEmpty()) return logins.take(10)

        val host = extractHost(query)
        return logins.mapNotNull { card ->
            val cardHost = extractHost(card.url.value.lowercase(Locale.ROOT))
            val title = card.title.value.lowercase(Locale.ROOT)
            val score = when {
                cardHost.isNotEmpty() && cardHost == host -> 3
                cardHost.isNotEmpty() && (host.endsWith(".$cardHost") || cardHost.endsWith(".$host")) -> 2
                host.isNotEmpty() && title.contains(host) -> 1
                else -> 0
            }
            if (score > 0) card to score else null
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    fun matchPasskeys(rpId: String): List<Pair<Card, PasskeyCredential>> {
        val v = vault ?: return emptyList()
        val target = rpId.trim().lowercase(Locale.ROOT)
        val out = mutableListOf<Pair<Card, PasskeyCredential>>()
        for (card in v.activeCards()) {
            for (pk in card.passkeys.value) {
                val pkRp = pk.rpId.lowercase(Locale.ROOT)
                if (target.isEmpty() || pkRp == target || target.endsWith(".$pkRp")) {
                    out.add(card to pk)
                }
            }
        }
        return out
    }

    private fun extractHost(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return ""
        return runCatching {
            val withScheme = if (cleaned.contains("://")) cleaned else "https://$cleaned"
            URI(withScheme).host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: cleaned
        }.getOrElse { cleaned.removePrefix("www.") }
    }
}
