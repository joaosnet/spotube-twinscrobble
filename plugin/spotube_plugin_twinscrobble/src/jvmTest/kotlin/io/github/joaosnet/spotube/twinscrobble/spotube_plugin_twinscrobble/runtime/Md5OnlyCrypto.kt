package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.runtime

import org.spotube.plugin_interfaces.host_apis.CryptoAPI
import org.spotube.plugin_interfaces.host_apis.GenerateKeyPairAlgorithms
import org.spotube.plugin_interfaces.host_apis.HashAlgorithms
import org.spotube.plugin_interfaces.host_apis.LegacyCipherAlgorithms
import org.spotube.plugin_interfaces.host_apis.MACKeyGeneratorAlgorithms
import org.spotube.plugin_interfaces.host_apis.MACSignatureAlgorithms
import org.spotube.plugin_interfaces.host_apis.SignAlgorithms
import java.security.MessageDigest

/** Host crypto stand-in: the plugin only needs MD5 (Last.fm signatures). */
class Md5OnlyCrypto : CryptoAPI {
    override suspend fun hash(algorithm: HashAlgorithms, data: ByteArray): ByteArray = hashBlocking(algorithm, data)

    override fun hashBlocking(algorithm: HashAlgorithms, data: ByteArray): ByteArray {
        check(algorithm == HashAlgorithms.MD5) { "only MD5 is used" }
        return MessageDigest.getInstance("MD5").digest(data)
    }

    override suspend fun generateRandomBytes(size: Int): ByteArray = ByteArray(size)
    override suspend fun generateMACKey(algorithm: MACKeyGeneratorAlgorithms): ByteArray = unused()
    override fun generateMACKeyBlocking(algorithm: MACKeyGeneratorAlgorithms): ByteArray = unused()
    override suspend fun signWithMACKey(algorithm: MACSignatureAlgorithms, key: ByteArray, data: ByteArray): ByteArray = unused()
    override fun signWithMACKeyBlocking(algorithm: MACSignatureAlgorithms, key: ByteArray, data: ByteArray): ByteArray = unused()
    override suspend fun verifyMACSignatureWithKey(algorithm: MACSignatureAlgorithms, key: ByteArray, signature: ByteArray, data: ByteArray): Boolean = unused()
    override fun verifyMACSignatureWithKeyBlocking(algorithm: MACSignatureAlgorithms, key: ByteArray, signature: ByteArray, data: ByteArray): Boolean = unused()
    override suspend fun generateKeyPair(algorithm: GenerateKeyPairAlgorithms): Pair<ByteArray, ByteArray> = unused()
    override fun generateKeyPairBlocking(algorithm: GenerateKeyPairAlgorithms): Pair<ByteArray, ByteArray> = unused()
    override suspend fun signWithPrivateKey(algorithm: SignAlgorithms, data: ByteArray, privateKey: ByteArray): ByteArray = unused()
    override fun signWithPrivateKeyBlocking(algorithm: SignAlgorithms, data: ByteArray, privateKey: ByteArray): ByteArray = unused()
    override suspend fun verifySignatureWithPublicKey(algorithm: SignAlgorithms, data: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean = unused()
    override fun verifySignatureWithPublicKeyBlocking(algorithm: SignAlgorithms, data: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean = unused()
    override suspend fun encryptLegacy(algorithm: LegacyCipherAlgorithms, key: ByteArray, data: ByteArray, iv: ByteArray?): ByteArray = unused()
    override suspend fun decryptLegacy(algorithm: LegacyCipherAlgorithms, key: ByteArray, cipherText: ByteArray, iv: ByteArray?): ByteArray = unused()

    private fun unused(): Nothing = error("not used by TwinScrobble")
}
