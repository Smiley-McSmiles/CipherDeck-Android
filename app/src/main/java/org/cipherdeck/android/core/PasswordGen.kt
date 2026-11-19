package org.cipherdeck.android.core

import java.security.SecureRandom
import kotlin.math.log2

object PasswordGen {
    enum class GeneratorMode {
        RandomChars,
        Passphrase,
    }

    enum class StrengthLevel(val label: String) {
        Weak("Weak"),
        Fair("Fair"),
        Good("Good"),
        Strong("Strong"),
        VeryStrong("Very Strong"),
    }

    data class Config(
        val mode: GeneratorMode = GeneratorMode.RandomChars,
        val length: Int = 20,
        val uppercase: Boolean = true,
        val lowercase: Boolean = true,
        val digits: Boolean = true,
        val symbols: Boolean = true,
        val excludeAmbiguous: Boolean = false,
        val wordCount: Int = 5,
        val separator: String = "-",
        val capitalizeWords: Boolean = true,
        val appendNumber: Boolean = true,
    )

    data class GeneratedPassword(
        val password: String,
        val entropyBits: Double,
        val strength: StrengthLevel,
    )

    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val UPPER_NO_AMB = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val LOWER_NO_AMB = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "0123456789"
    private const val DIGITS_NO_AMB = "23456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/"

    private val WORDS = arrayOf(
        "acorn", "amber", "anchor", "anvil", "apple", "arctic", "arrow", "aspen",
        "atlas", "autumn", "badge", "bamboo", "banjo", "barley", "barrel", "basalt",
        "beacon", "beaver", "breeze", "briar", "bridge", "bronze", "brook", "canyon",
        "carbon", "cedar", "chalet", "cherry", "cinder", "citadel", "clover", "cobalt",
        "comet", "compass", "copper", "coral", "cougar", "crater", "creek", "crimson",
        "crystal", "cypress", "dagger", "dawn", "delta", "desert", "diamond", "dolphin",
        "dragon", "drift", "eagle", "echo", "eclipse", "elder", "emerald", "ember",
        "falcon", "fern", "fjord", "flint", "forest", "forge", "fossil", "frost",
        "galaxy", "garnet", "geyser", "glacier", "granite", "gravel", "griffin", "grove",
        "harbor", "harvest", "haven", "hawk", "hazel", "heather", "helmet", "heron",
        "horizon", "hunter", "indigo", "iris", "island", "ivory", "jade", "jaguar",
        "jasper", "juniper", "kestrel", "kettle", "lantern", "larch", "laurel", "lava",
        "ledger", "lichen", "lilac", "linden", "lotus", "lunar", "lynx", "magnet",
        "maple", "marble", "meadow", "mercury", "mesa", "meteor", "mineral", "mirage",
        "monarch", "monsoon", "mosaic", "moss", "mountain", "nebula", "nectar", "needle",
        "noble", "north", "nutmeg", "oak", "oasis", "obsidian", "ocean", "olive",
        "onyx", "opal", "orbit", "orchid", "oriole", "osprey", "otter", "outpost",
        "owl", "paddle", "panther", "parchment", "pebble", "pelican", "pepper", "phoenix",
        "pioneer", "planet", "platinum", "plume", "polar", "poplar", "prairie", "prism",
        "pulsar", "quartz", "quiver", "rabbit", "radish", "raptor", "raven", "redwood",
        "reef", "ridge", "ripple", "river", "robin", "rocket", "ruby", "saffron",
        "sage", "salmon", "sapphire", "saturn", "scarlet", "schooner", "sequoia", "shadow",
        "shale", "shelter", "shield", "sierra", "silver", "skylark", "slate", "solstice",
        "sparrow", "spectrum", "spruce", "starlight", "stone", "storm", "stream", "summit",
        "sunbeam", "sunset", "sycamore", "talisman", "tamarack", "tangerine", "tempest", "thistle",
        "thunder", "timber", "topaz", "torch", "torrent", "trail", "trident", "tundra",
        "tulip", "turret", "umbra", "unicorn", "valley", "velvet", "venture", "vermilion",
        "vertex", "vesper", "violet", "viper", "volcano", "voyager", "walnut", "warden",
        "waterfall", "whisper", "wildflower", "willow", "winter", "wolf", "wren", "zenith",
        "zephyr", "zinc", "zircon",
    )

    private val rng = SecureRandom()

    fun strengthFromEntropy(bits: Double): StrengthLevel = when {
        bits < 40.0 -> StrengthLevel.Weak
        bits < 60.0 -> StrengthLevel.Fair
        bits < 80.0 -> StrengthLevel.Good
        bits < 105.0 -> StrengthLevel.Strong
        else -> StrengthLevel.VeryStrong
    }

    fun estimateEntropyBits(password: String): Double {
        if (password.isEmpty()) return 0.0
        var hasLower = false
        var hasUpper = false
        var hasDigit = false
        var hasSymbol = false
        var hasSpace = false
        for (c in password) {
            when {
                c in 'a'..'z' -> hasLower = true
                c in 'A'..'Z' -> hasUpper = true
                c in '0'..'9' -> hasDigit = true
                c.isWhitespace() -> hasSpace = true
                else -> hasSymbol = true
            }
        }
        var pool = 0
        if (hasLower) pool += 26
        if (hasUpper) pool += 26
        if (hasDigit) pool += 10
        if (hasSymbol) pool += 26
        if (hasSpace) pool += 1
        if (pool == 0) pool = 64
        return password.length.toDouble() * log2(pool.toDouble())
    }

    fun generate(cfg: Config): GeneratedPassword = when (cfg.mode) {
        GeneratorMode.RandomChars -> generateRandomChars(cfg)
        GeneratorMode.Passphrase -> generatePassphrase(cfg)
    }

    private fun generateRandomChars(cfg: Config): GeneratedPassword {
        val length = cfg.length.coerceIn(4, 128)
        val pools = mutableListOf<String>()
        if (cfg.uppercase) pools += if (cfg.excludeAmbiguous) UPPER_NO_AMB else UPPER
        if (cfg.lowercase) pools += if (cfg.excludeAmbiguous) LOWER_NO_AMB else LOWER
        if (cfg.digits) pools += if (cfg.excludeAmbiguous) DIGITS_NO_AMB else DIGITS
        if (cfg.symbols) pools += SYMBOLS
        if (pools.isEmpty()) pools += LOWER

        val combined = pools.joinToString("")
        val chars = CharArray(length)
        var idx = 0
        for (pool in pools) {
            if (idx < length) {
                chars[idx++] = pool[rng.nextInt(pool.length)]
            }
        }
        while (idx < length) {
            chars[idx++] = combined[rng.nextInt(combined.length)]
        }
        // Fisher-Yates shuffle with SecureRandom
        for (i in chars.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        val pw = String(chars)
        val entropy = length.toDouble() * log2(combined.length.toDouble())
        return GeneratedPassword(pw, entropy, strengthFromEntropy(entropy))
    }

    private fun generatePassphrase(cfg: Config): GeneratedPassword {
        val count = cfg.wordCount.coerceIn(3, 12)
        val parts = MutableList(count) {
            val word = WORDS[rng.nextInt(WORDS.size)]
            if (cfg.capitalizeWords) word.replaceFirstChar { it.uppercaseChar() } else word
        }
        var entropy = count.toDouble() * log2(WORDS.size.toDouble())
        if (cfg.appendNumber) {
            val num = 10 + rng.nextInt(90)
            parts[parts.lastIndex] = parts.last() + num.toString()
            entropy += log2(90.0)
        }
        val pw = parts.joinToString(cfg.separator)
        return GeneratedPassword(pw, entropy, strengthFromEntropy(entropy))
    }
}
