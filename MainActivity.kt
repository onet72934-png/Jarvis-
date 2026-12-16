package com.jarvis.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private val lines = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        logView = findViewById(R.id.log)
        val et = findViewById<EditText>(R.id.etCmd)

        findViewById<Button>(R.id.btnPerms).setOnClickListener { askPermissions() }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        findViewById<Button>(R.id.btnAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            if (granted(Manifest.permission.RECORD_AUDIO)) {
                ContextCompat.startForegroundService(this, Intent(this, JarvisService::class.java))
            } else {
                askPermissions()
            }
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, JarvisService::class.java))
        }

        findViewById<Button>(R.id.btnRun).setOnClickListener {
            val cmd = et.text.toString()
            if (cmd.isNotBlank()) {
                addLog("आपने लिखा: $cmd")
                Commander(this) { addLog("Jarvis: $it") }.handle(cmd)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        JarvisLog.listener = { addLog(it) }
        refreshStatus()
    }

    override fun onPause() {
        JarvisLog.listener = null
        super.onPause()
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun askPermissions() {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        ActivityCompat.requestPermissions(this, list.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun refreshStatus() {
        fun ok(b: Boolean) = if (b) "✅" else "❌"
        status.text = "${ok(granted(Manifest.permission.RECORD_AUDIO))} माइक   " +
            "${ok(granted(Manifest.permission.CALL_PHONE))} कॉल   " +
            "${ok(granted(Manifest.permission.READ_CONTACTS))} संपर्क\n" +
            "${ok(Settings.canDrawOverlays(this))} दूसरे ऐप के ऊपर दिखाना   " +
            "${ok(JarvisAccessibilityService.instance != null)} Accessibility"
    }

    private fun addLog(msg: String) {
        lines.addFirst(msg)
        while (lines.size > 40) lines.removeLast()
        logView.text = lines.joinToString("\n")
    }
}
