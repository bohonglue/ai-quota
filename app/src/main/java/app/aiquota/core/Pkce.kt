package app.aiquota.core

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/** OAuth PKCE：產生 code_verifier / code_challenge / state */
object Pkce {
    private val random = SecureRandom()

    fun randomToken(bytes: Int = 32): String {
        val b = ByteArray(bytes).also { random.nextBytes(it) }
        return b64(b)
    }

    fun challenge(verifier: String): String =
        b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private fun b64(b: ByteArray) =
        Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
