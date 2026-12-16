package com.cardlab.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl

class StudioCanvaConnection(context:Context){
    data class Settings(val endpoint:String,val session:String,val publicAccount:Boolean=false)

    companion object {
        internal fun importProfile(profile: String): Settings {
            require(profile.length <= 4096)
            val json = JSONObject(profile)
            return validate(Settings(json.getString("endpoint"), json.getString("session")))
        }

        private fun validate(settings: Settings): Settings {
            val url = settings.endpoint.toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
            require(settings.session.matches(Regex("[A-Za-z0-9_-]{43}")))
            return settings.copy(endpoint = url.toString())
        }
    }
    private val appContext = context.applicationContext
    private val file=AtomicFile(File(context.noBackupFilesDir,"studio-canva-connection"))
    private val alias="cardlab.studio.canva.connection.v1"
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(alias,null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun save(settings:Settings){
        val validated = validate(settings)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val bytes=cipher.doFinal(JSONObject().put("endpoint",validated.endpoint).put("session",validated.session).put("public",validated.publicAccount).toString().toByteArray(Charsets.UTF_8))
        require(cipher.iv.size==12)
        val out=file.startWrite()
        try{out.write(cipher.iv);out.write(bytes);file.finishWrite(out)}catch(e:Exception){file.failWrite(out);throw e}
    }
    fun load():Settings?{
        if(!file.baseFile.exists())return null
        val bytes=file.readFully()
        require(bytes.size in 29..16384)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        val data=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        return Settings(data.getString("endpoint"),data.getString("session"),data.optBoolean("public"))
    }
    fun clear(){file.delete()}

    internal val enrollmentCheckpoint = SessionStore(appContext, "canva_enrollment")
    internal val returnCheckpoint = SessionStore(appContext, "canva_return")

    internal fun fingerprint(settings: Settings): String =
        opaqueAudioId(settings.endpoint + "\n" + settings.session)

    internal fun exportCheckpoint(settings: Settings, designId: String): SessionStore {
        val key = opaqueAudioId(settings.endpoint + "\n" + settings.session + "\n" + designId)
        return SessionStore(appContext, "canva_export_$key")
    }
    internal fun autofillCheckpoint(settings: Settings, design: StudioDesign, back: Boolean): SessionStore {
        val pixels = CanvaGeometry.pixels(design.dimensions)
        val key = opaqueAudioId("${settings.endpoint}\n${settings.session}\n${design.id}\n$back\n$pixels")
        return SessionStore(appContext, "canva_autofill_$key")
    }
}
