package de.tvsend

import java.security.SecureRandom

/**
 * Der Code steht auf dem Fernseher und schaltet die Einrichtungsseite frei.
 * Dort bekommt das iPhone den dauerhaften Schlüssel für den Kurzbefehl.
 */
class Pairing(val token: String, private val onCodeChanged: () -> Unit = {}) {
    @Volatile var code = newCode()
        private set
    private var failures = 0

    @Synchronized
    fun tryCode(input: String): Boolean {
        if (input.filter { it.isDigit() } == code) {
            failures = 0
            return true
        }
        if (++failures >= 5) {
            failures = 0
            code = newCode()
            onCodeChanged()
        }
        return false
    }

    fun isValidToken(input: String?) =
        input != null && java.security.MessageDigest.isEqual(input.toByteArray(), token.toByteArray())

    companion object {
        private val random = SecureRandom()
        private fun newCode() = "%06d".format(random.nextInt(1_000_000))
        fun newToken(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
