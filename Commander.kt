package com.jarvis.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** टेक्स्ट को एक जैसा बनाता है: छोटे अक्षर, नुक्ता हटाना (फ़ -> फ), चिह्न हटाना */
fun normalize(s: String): String =
    Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace("़", "")
        .replace(Regex("[,.!?।\"']"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

/**
 * बोले गए कमांड (हिंदी/अंग्रेज़ी) को समझकर फ़ोन पर काम करता है।
 * say() से जवाब बोला/दिखाया जाता है।
 */
class Commander(private val ctx: Context, private val say: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())

    private val waWords = listOf(
        "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सएप", "वॉट्सऐप", "व्हाट्सप", "व्हाट्सअप",
        "whatsapp", "whats app"
    )

    private val fillerWords = setOf(
        "कॉल", "काल", "call", "करो", "लगाओ", "लगा", "दो", "को", "फोन", "phone", "dial",
        "डायल", "जी", "मुझे", "please", "प्लीज", "video", "वीडियो", "से", "पर", "में",
        "कर", "to", "on", "voice", "वॉइस"
    ).map { normalize(it) }.toSet()

    private val openFillers = setOf(
        "खोलो", "खोल", "दो", "ओपन", "open", "ऐप", "एप", "app", "चलाओ", "चालू", "करो",
        "लॉन्च", "launch", "start", "को", "जी", "कर", "प्लीज", "please"
    ).map { normalize(it) }.toSet()

    private val nameAlias: Map<String, List<String>> = mapOf(
        "मम्मी" to listOf("mummy", "mom", "maa", "mama", "मां", "माँ"),
        "मां" to listOf("mummy", "mom", "maa", "मम्मी"),
        "पापा" to listOf("papa", "dad", "pappa"),
        "भैया" to listOf("bhaiya", "bhai", "भाई"),
        "भाई" to listOf("bhai", "bhaiya", "भैया"),
        "दीदी" to listOf("didi", "sister"),
        "घर" to listOf("home", "ghar")
    ).mapKeys { normalize(it.key) }

    private val appAlias: Map<String, String> = (mapOf(
        "यूट्यूब" to "youtube", "इंस्टाग्राम" to "instagram", "कैमरा" to "camera",
        "सेटिंग" to "settings", "सेटिंग्स" to "settings", "गैलरी" to "gallery",
        "फोटो" to "photos", "क्रोम" to "chrome", "मैप्स" to "maps", "मैप" to "maps",
        "जीमेल" to "gmail", "फेसबुक" to "facebook", "कैलकुलेटर" to "calculator",
        "घड़ी" to "clock", "प्ले स्टोर" to "play store", "टेलीग्राम" to "telegram",
        "स्पॉटिफाई" to "spotify", "संपर्क" to "contacts", "कॉन्टैक्ट्स" to "contacts",
        "मैसेज" to "messages", "पेटीएम" to "paytm", "फोनपे" to "phonepe",
        "गूगल पे" to "google pay", "जीपे" to "google pay", "फोन" to "phone"
    ) + waWords.associateWith { "whatsapp" }).mapKeys { normalize(it.key) }

    // ---------------------------------------------------------------- मुख्य राउटर

    fun handle(raw: String) {
        val t = normalize(raw)
        if (t.isEmpty()) return
        val wa = waWords.any { t.contains(normalize(it)) }

        when {
            has(t, "अनलॉक", "unlock") -> unlock()
            has(t, "स्क्रीन बंद", "स्क्रीन ऑफ", "फोन लॉक", "लॉक करो", "लॉक कर दो", "screen off") -> lockScreen()
            has(t, "स्क्रीन चालू", "स्क्रीन ऑन", "स्क्रीन जलाओ", "screen on") -> { wake(); say("स्क्रीन चालू कर दी") }
            wa && isCall(t) -> whatsappCall(t)
            wa && has(t, "मैसेज", "संदेश", "message", "भेज") -> whatsappMessage(t)
            isCall(t) -> phoneCall(t)
            has(t, "टॉर्च", "फ्लैशलाइट", "torch", "flashlight") -> torch(!has(t, "बंद", "off", "बुझा"))
            has(t, "आवाज", "वॉल्यूम", "volume", "साउंड") -> volume(t)
            has(t, "वापस जाओ", "पीछे", "back") -> nav(AccessibilityService.GLOBAL_ACTION_BACK, "पीछे जा रहा हूँ")
            has(t, "रीसेंट", "recent", "ऐप स्विच") -> nav(AccessibilityService.GLOBAL_ACTION_RECENTS, "रीसेंट ऐप्स")
            has(t, "नोटिफिकेशन", "notification") -> nav(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "नोटिफिकेशन खोल दिए")
            has(t, "होम", "home") -> nav(AccessibilityService.GLOBAL_ACTION_HOME, "होम स्क्रीन")
            has(t, "स्क्रॉल", "scroll", "नीचे जाओ", "ऊपर जाओ") -> scroll(has(t, "नीचे", "down"))
            has(t, "क्या समय", "समय क्या", "टाइम क्या", "कितने बजे", "what time") -> tellTime()
            has(t, "खोल", "ओपन", "open", "चलाओ", "लॉन्च", "launch", "चालू करो", "start") -> openApp(t)
            else -> say("समझ नहीं आया: $raw")
        }
    }

    // ---------------------------------------------------------------- मदद के फ़ंक्शन

    private fun has(t: String, vararg keys: String) = keys.any { t.contains(normalize(it)) }

    private fun isCall(t: String) =
        t.split(" ").any { it in setOf("कॉल", "काल", "call", "dial", "डायल").map(::normalize) } ||
            has(t, "फोन लगा", "फोन कर")

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    private fun acc(): JarvisAccessibilityService? {
        val s = JarvisAccessibilityService.instance
        if (s == null) say("पहले ऐप में Accessibility सेवा चालू कीजिए")
        return s
    }

    private fun start(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    private fun stripWa(t: String): String {
        var s = t
        waWords.forEach { s = s.replace(normalize(it), " ") }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun nameFrom(s: String): String =
        s.split(" ").filter { it.isNotBlank() && it !in fillerWords }.joinToString(" ")

    private fun candidates(q: String): List<String> =
        (listOf(q) + (nameAlias[q] ?: emptyList())).map { normalize(it) }

    private fun score(name: String, cands: List<String>): Int {
        val n = normalize(name)
        var best = 0
        for (c in cands) {
            if (c.isBlank()) continue
            val s = when {
                n == c -> 4
                n.split(" ").any { it == c } -> 3
                n.startsWith(c) -> 2
                n.contains(c) -> 1
                else -> 0
            }
            if (s > best) best = s
        }
        return best
    }

    /** संपर्क (नाम, नंबर) खोजता है */
    private fun findContact(q: String): Pair<String, String>? {
        if (q.isBlank() || !granted(Manifest.permission.READ_CONTACTS)) return null
        val cands = candidates(q)
        var best: Pair<String, String>? = null
        var bestScore = 0
        val P = ContactsContract.CommonDataKinds.Phone
        ctx.contentResolver.query(
            P.CONTENT_URI, arrayOf(P.DISPLAY_NAME, P.NUMBER), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                val s = score(name, cands)
                if (s > bestScore) {
                    bestScore = s
                    best = name to num
                }
            }
        }
        return best
    }

    /** व्हाट्सएप कॉल वाली संपर्क-पंक्ति खोजता है */
    private fun findWaData(q: String, mime: String): Uri? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        val cands = candidates(q)
        var bestId: Long? = null
        var bestScore = 0
        ctx.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DISPLAY_NAME),
            "${ContactsContract.Data.MIMETYPE}=?", arrayOf(mime), null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val s = score(name, cands)
                if (s > bestScore) {
                    bestScore = s
                    bestId = c.getLong(0)
                }
            }
        }
        return bestId?.let { Uri.parse("content://com.android.contacts/data/$it") }
    }

    // ---------------------------------------------------------------- कॉल

    private fun phoneCall(t: String) {
        val q = nameFrom(t)
        val digits = q.filter { it.isDigit() || it == '+' }
        val number = if (digits.count { it.isDigit() } >= 6) digits else findContact(q)?.second
        if (number == null) {
            say(if (q.isBlank()) "किसे कॉल करना है?" else "$q का नंबर नहीं मिला")
            return
        }
        if (!granted(Manifest.permission.CALL_PHONE)) {
            say("कॉल की अनुमति चाहिए")
            return
        }
        if (start(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))) {
            say(if (q.isBlank()) "कॉल लगा रहा हूँ" else "$q को कॉल लगा रहा हूँ")
        } else say("कॉल नहीं लगा पाया")
    }

    private fun whatsappCall(t: String) {
        val q = nameFrom(stripWa(t))
        val video = has(t, "वीडियो", "video")
        val mime = if (video) "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        else "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        val uri = if (q.isBlank()) null else findWaData(q, mime)
        if (uri == null) {
            say(if (q.isBlank()) "व्हाट्सएप पर किसे कॉल करना है?" else "$q का व्हाट्सएप संपर्क नहीं मिला")
            return
        }
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).setPackage("com.whatsapp")
        if (start(i)) say("$q को व्हाट्सएप ${if (video) "वीडियो " else ""}कॉल लगा रहा हूँ")
        else say("व्हाट्सएप कॉल नहीं खुल पाई")
    }

    private fun whatsappMessage(t: String) {
        val s = stripWa(t).replace(Regex("^(पर|में|on)\\s+"), "")
        val idx = s.indexOf(" को ")
        if (idx < 0) {
            say("ऐसे बोलिए: व्हाट्सएप पर रोहित को मैसेज भेजो कि मैं आ रहा हूँ")
            return
        }
        val name = s.substring(0, idx).trim()
        val msg = s.substring(idx + 4).trim()
            .replace(Regex("^(मैसेज|संदेश|message|msg)\\s*"), "")
            .replace(Regex("^(भेज दो|भेजो|भेजिए|भेज|करो|send|लिखो|कहो)\\s*"), "")
            .replace(Regex("^कि\\s*"), "")
            .trim()

        val digits0 = name.filter { it.isDigit() }
        val rawNumber = if (digits0.length >= 6) digits0 else findContact(name)?.second
        if (rawNumber == null) {
            say("$name का नंबर नहीं मिला")
            return
        }
        val d = rawNumber.filter { it.isDigit() }
        val full = if (d.length == 10) "91$d" else d
        val uri = Uri.parse("https://wa.me/$full" + if (msg.isNotBlank()) "?text=" + Uri.encode(msg) else "")

        val opened = start(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")) ||
            start(Intent(Intent.ACTION_VIEW, uri))
        if (!opened) {
            say("व्हाट्सएप नहीं खुल पाया")
            return
        }
        if (msg.isNotBlank() && JarvisAccessibilityService.instance != null) {
            JarvisAccessibilityService.autoSendUntil = System.currentTimeMillis() + 10_000
            say("$name को मैसेज भेज रहा हूँ")
        } else {
            say("$name की चैट खोल दी")
        }
    }

    // ---------------------------------------------------------------- स्क्रीन

    @Suppress("DEPRECATION")
    private fun wake() {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "Jarvis:wake"
        )
        wl.acquire(5000)
    }

    private fun lockScreen() {
        val s = acc() ?: return
        if (Build.VERSION.SDK_INT < 28) {
            say("इस Android वर्शन पर स्क्रीन बंद करना सपोर्टेड नहीं है")
            return
        }
        say("स्क्रीन बंद कर रहा हूँ")
        main.postDelayed({ s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }, 1500)
    }

    private fun unlock() {
        val s = acc() ?: return
        wake()
        main.postDelayed({ s.swipeUp() }, 900)
        main.postDelayed({
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (km.isKeyguardLocked) say("फ़ोन में PIN या पैटर्न लगा है, उसे आप खुद डाल दीजिए")
            else say("फ़ोन अनलॉक हो गया")
        }, 2200)
    }

    private fun nav(action: Int, label: String) {
        val s = acc() ?: return
        s.performGlobalAction(action)
        say(label)
    }

    private fun scroll(down: Boolean) {
        val s = acc() ?: return
        s.scroll(down)
    }

    // ---------------------------------------------------------------- बाकी

    private fun torch(on: Boolean) {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.first {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cm.setTorchMode(id, on)
            say(if (on) "टॉर्च चालू" else "टॉर्च बंद")
        } catch (e: Exception) {
            say("टॉर्च नहीं चला पाया")
        }
    }

    private fun volume(t: String) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val dir = when {
            has(t, "म्यूट", "mute") -> AudioManager.ADJUST_MUTE
            has(t, "कम", "घटा", "धीमा", "down", "decrease") -> AudioManager.ADJUST_LOWER
            has(t, "बढ़ा", "ज्यादा", "तेज", "up", "increase") -> AudioManager.ADJUST_RAISE
            else -> {
                say("आवाज़ बढ़ानी है या कम?")
                return
            }
        }
        repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
        say("ठीक है")
    }

    private fun tellTime() {
        say("अभी " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) + " हुए हैं")
    }

    private fun openApp(t: String) {
        val name = t.split(" ").filter { it.isNotBlank() && it !in openFillers }.joinToString(" ")
        if (name.isBlank()) {
            say("कौन सा ऐप खोलना है?")
            return
        }
        val q = normalize(appAlias[name] ?: name)
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val hit = apps.firstOrNull { normalize(it.loadLabel(pm).toString()) == q }
            ?: apps.firstOrNull { normalize(it.loadLabel(pm).toString()).contains(q) }
        val intent = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (intent != null && start(intent)) say("${hit.loadLabel(pm)} खोल रहा हूँ")
        else say("$name नाम का ऐप नहीं मिला")
    }
}
