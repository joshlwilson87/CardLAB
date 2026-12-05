package com.cardlab.android
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionStore(context: Context, private val name: String = "session") {
 private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
 private val alias = "cardlab.session.v1"
 private fun key(): SecretKey {
  val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
  return (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
   init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  }.generateKey()
 }
 @Synchronized fun save(value: String) {
  val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
  if (name != "session") c.updateAAD(name.toByteArray(Charsets.UTF_8))
  val encoded = Base64.encodeToString(c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
  check(prefs.edit().putString("auth", encoded).commit()) { "Session storage failed" }
 }
 @Synchronized fun load(): String? = prefs.getString("auth", null)?.let {
  val b = Base64.decode(it, Base64.NO_WRAP)
  val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0,12))) }
  if (name != "session") c.updateAAD(name.toByteArray(Charsets.UTF_8))
  c.doFinal(b.copyOfRange(12,b.size)).toString(Charsets.UTF_8)
 }
 @Synchronized fun clear() { check(prefs.edit().clear().commit()) }
}
