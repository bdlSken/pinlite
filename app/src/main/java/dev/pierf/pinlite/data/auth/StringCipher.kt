package dev.pierf.pinlite.data.auth

interface StringCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}
