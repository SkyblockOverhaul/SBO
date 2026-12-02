package net.sbo.mod.utils.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A sealed copy of a Diana tracker, saved in its own file. Changes made outside SBO are undone with it when the
 * file loads. A tracker whose seal was changed as well can't be brought back, it is marked as edited until it is reset.
 * The seal belongs to one account, a tracker copied into the folder of another account counts as changed.
 */
internal object TrackerSeal {
    private const val FIELD = "seal"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    // Needs to stay the same across versions, otherwise every update would mark the trackers as edited
    private const val KEY = "sbo-tracker-seal:373820cd02c880e22a50bf2758e4b559b0954fc957c214c7"

    private val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(KEY.toByteArray()), "AES")
    private val random = SecureRandom()

    /**
     * The tracker as saved, with a seal of exactly the values that get written, made for the account [uuid].
     * Null makes a seal like the versions before the account folders did, without an account.
     */
    internal fun sealed(tree: JsonObject, fileName: String, uuid: String? = SboFolder.uuid): JsonObject {
        tree.remove(FIELD)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val box = cipher(Cipher.ENCRYPT_MODE, iv, aad(fileName, uuid)).doFinal(pack(tree.toString()))
        tree.addProperty(FIELD, Base64.getEncoder().encodeToString(iv + box))
        return tree
    }

    internal fun isSealed(tree: JsonObject): Boolean = tree.has(FIELD)

    /**
     * The tracker the seal was made from, null when the seal itself was changed or belongs to another account.
     * [ownsLegacy] says whether a seal of a version before the account folders still counts for [uuid].
     */
    internal fun original(
        tree: JsonObject,
        fileName: String,
        uuid: String = SboFolder.uuid,
        ownsLegacy: () -> Boolean = SboFolder::ownsLegacyFiles,
    ): JsonObject? {
        val raw = runCatching { Base64.getDecoder().decode(tree.get(FIELD).asString) }.getOrNull() ?: return null
        return open(raw, aad(fileName, uuid))
            // Seals of older versions have no account, only the account that got their files keeps them
            ?: if (ownsLegacy()) open(raw, aad(fileName, null)) else null
    }

    private fun open(raw: ByteArray, aad: ByteArray): JsonObject? = runCatching {
        val plain = cipher(Cipher.DECRYPT_MODE, raw.copyOf(IV_BYTES), aad).doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
        JsonParser.parseString(unpack(plain)).asJsonObject
    }.getOrNull()

    /**
     * Binds the seal to the account and the file name. Only the name counts, not the folder: the alpha copy has the same
     * name, so it may hold the main data. Seals of older versions were made with the name alone (uuid null).
     */
    private fun aad(fileName: String, uuid: String?): ByteArray {
        val name = fileName.substringAfterLast('/')
        return (if (uuid == null) name else "$uuid/$name").toByteArray()
    }

    /** True when the file holds other values than the ones that were sealed. */
    internal fun changed(tree: JsonObject, original: JsonObject): Boolean = tree.deepCopy().apply { remove(FIELD) } != original

    private fun cipher(mode: Int, iv: ByteArray, aad: ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(TAG_BITS, iv))
        updateAAD(aad)
    }

    private fun pack(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private fun unpack(bytes: ByteArray): String = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
}
