package com.effmobile.languagepractice.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal const val PROXY_URL = "http://127.0.0.1:8787"

internal val proxyHttp = OkHttpClient.Builder()
    .readTimeout(100, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

internal class ProxyAccess(context: Context) {
    private val tokenFile = File(context.noBackupFilesDir, "local-proxy-token")

    suspend fun loadToken(): String = withContext(Dispatchers.IO) {
        if (tokenFile.isFile) tokenFile.readText().trim() else ""
    }

    suspend fun saveToken(token: String) = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("proxy-token-", null, tokenFile.parentFile)
        try {
            temporary.writeText(token)
            if (!temporary.renameTo(tokenFile)) throw IOException("Cannot save proxy settings")
        } finally {
            temporary.delete()
        }
    }
}
