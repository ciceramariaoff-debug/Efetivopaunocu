package com.desk.doze

import android.accounts.AccountManager
import android.app.Activity
import android.app.ActivityOptions
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Process
import rikka.shizuku.Shizuku
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("desk", MODE_PRIVATE) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    private fun js(code: String) = web.evaluateJavascript(code, null)
    override fun onResume() { super.onResume(); js("window.refresh&&refresh()") }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); js("window.closeAll&&closeAll()") }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = js("window.closeAll&&closeAll()")

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code != 1 || result != RESULT_OK) return
        val email = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return
        prefs.edit().putString("email", email).apply()
        js("window.refresh&&refresh()")
    }

    private fun start(i: Intent) = runOnUiThread {
        try { startActivity(i) } catch (e: Exception) { js("toast('Não foi possível abrir')") }
    }

    private fun hasShizuku() = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) { false }

    private fun shell(vararg cmd: String): Boolean = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess",
            Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        (m.invoke(null, cmd, null, null) as java.lang.Process).waitFor() == 0
    } catch (e: Exception) { false }

    private fun say(t: String) = runOnUiThread { js("toast(${JSONObject.quote(t)})") }
    private val launcher by lazy { getSystemService(LauncherApps::class.java) }

    inner class Bridge {
        @JavascriptInterface fun shortcuts(pkg: String): String {
            val list = JSONArray()
            try {
                val q = LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
                launcher.getShortcuts(q, Process.myUserHandle())?.filter { it.isEnabled }?.forEach {
                    list.put(JSONObject().put("id", it.id).put("l", (it.shortLabel ?: it.id).toString()))
                }
            } catch (e: Exception) { } // só funciona como tela inicial
            return list.toString()
        }
        @JavascriptInterface fun shortcut(pkg: String, id: String) = runOnUiThread {
            try { launcher.startShortcut(pkg, id, null, null, Process.myUserHandle()) }
            catch (e: Exception) { say("Atalho indisponível") }
        }
        @JavascriptInterface fun window(pkg: String) {
            val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
            if (hasShizuku() && shell("am", "start", "--windowingMode", "5", "-n", i.component!!.flattenToString())) return
            val m = resources.displayMetrics
            val o = ActivityOptions.makeBasic().setLaunchBounds(
                Rect(m.widthPixels / 10, m.heightPixels / 6, m.widthPixels * 9 / 10, m.heightPixels * 3 / 4))
            runOnUiThread { try { startActivity(i, o.toBundle()) } catch (e: Exception) { say("Não foi possível abrir") } }
        }
        @JavascriptInterface fun info(pkg: String) {
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
        @JavascriptInterface fun connect() {
            try {
                if (!Shizuku.pingBinder()) say("Abra o Shizuku e inicie o serviço")
                else if (hasShizuku()) say("Shizuku já conectado")
                else Shizuku.requestPermission(2)
            } catch (e: Exception) { say("Shizuku indisponível") }
        }
        @JavascriptInterface fun desktop() {
            if (!hasShizuku()) return say("Conecte o Shizuku primeiro")
            val ok = shell("settings", "put", "global", "enable_freeform_support", "1") &&
                shell("settings", "put", "global", "force_resizable_activities", "1")
            say(if (ok) "Ativado. Reinicie o celular" else "Não foi possível ativar")
        }
        @JavascriptInterface fun apps(): String {
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = JSONArray()
            packageManager.queryIntentActivities(query, 0)
                .map { it to it.loadLabel(packageManager).toString() }
                .filter { it.first.activityInfo.packageName != packageName }
                .sortedBy { it.second.lowercase() }
                .forEach { (info, name) ->
                    val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    info.loadIcon(packageManager).apply { setBounds(0, 0, 96, 96); draw(Canvas(bmp)) }
                    val out = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    list.put(JSONObject().put("n", name).put("p", info.activityInfo.packageName)
                        .put("i", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)))
                }
            return list.toString()
        }
        @JavascriptInterface fun open(pkg: String) {
            packageManager.getLaunchIntentForPackage(pkg)?.let { start(it) }
        }
        @JavascriptInterface fun store() {
            start(packageManager.getLaunchIntentForPackage("com.android.vending")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store")))
        }
        @JavascriptInterface fun settings() { start(Intent(Settings.ACTION_SETTINGS)) }
        @JavascriptInterface fun homeSettings() { start(Intent(Settings.ACTION_HOME_SETTINGS)) }
        @JavascriptInterface fun email(): String = prefs.getString("email", "") ?: ""
        @JavascriptInterface fun pickAccount() {
            val i = AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)
            runOnUiThread { startActivityForResult(i, 1) }
        }
    }
}
