package com.penscribe

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Setup checklist, language picker and a box to try writing in. */
class SettingsActivity : Activity() {

    private val recognizer = InkRecognizer()
    private lateinit var imm: InputMethodManager
    private lateinit var health: TextView
    private lateinit var modelStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        imm = getSystemService(InputMethodManager::class.java)

        findViewById<android.view.View>(R.id.root).background =
            DotGridDrawable(resources.displayMetrics.density)

        health = findViewById(R.id.health)
        modelStatus = findViewById(R.id.model_status)

        findViewById<Button>(R.id.btn_enable).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.btn_pick).setOnClickListener {
            imm.showInputMethodPicker()
        }

        val language = findViewById<EditText>(R.id.language)
        language.setText(Prefs.language(this))
        findViewById<Button>(R.id.btn_language).setOnClickListener {
            val tag = language.text.toString().trim().ifEmpty { Prefs.DEFAULT_LANGUAGE }
            Prefs.setLanguage(this, tag)
            recognizer.prepare(tag)
        }

        findViewById<android.widget.CheckBox>(R.id.floating_pad).apply {
            isChecked = Prefs.floatingPad(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setFloatingPad(this@SettingsActivity, on) }
        }
        if (FastInk.supported) {
            findViewById<android.view.View>(R.id.fast_ink_group).visibility = android.view.View.VISIBLE
            findViewById<android.widget.CheckBox>(R.id.fast_ink).apply {
                isChecked = Prefs.fastInk(this@SettingsActivity)
                setOnCheckedChangeListener { _, on ->
                    Prefs.setFastInk(this@SettingsActivity, on)
                    if (on) FastInk.reset()
                    refreshFastInkStatus()
                }
            }
        }

        findViewById<android.widget.RadioGroup>(R.id.password_mode).apply {
            check(
                if (Prefs.passwordUsesKeypad(this@SettingsActivity)) R.id.password_keypad
                else R.id.password_system
            )
            setOnCheckedChangeListener { _, id ->
                Prefs.setPasswordUsesKeypad(this@SettingsActivity, id == R.id.password_keypad)
            }
        }
        findViewById<android.widget.CheckBox>(R.id.diagnostics).apply {
            isChecked = Prefs.diagnostics(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setDiagnostics(this@SettingsActivity, on) }
        }

        // Writing in the Try it box is what proves pen writing works, so re-check on each change.
        findViewById<EditText>(R.id.playground).doAfterChange { refreshHealth() }

        recognizer.onStatusChanged = { modelStatus.text = it }
        recognizer.prepare(Prefs.language(this))
    }

    override fun onResume() {
        super.onResume()
        refreshHealth()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The keyboard picker is a dialog; re-check when it closes.
        if (hasFocus) refreshHealth()
    }

    override fun onDestroy() {
        recognizer.close()
        super.onDestroy()
    }

    private fun EditText.doAfterChange(action: () -> Unit) {
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = action()
        })
    }

    private fun refreshFastInkStatus() {
        if (!FastInk.supported) return
        findViewById<TextView>(R.id.fast_ink_status).text = FastInk.status(this)
    }

    private fun refreshHealth() {
        refreshFastInkStatus()
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val currentId = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val active = currentId?.startsWith("$packageName/") == true
        // Android caches isStylusHandwritingAvailable and can report false even when pen
        // writing works, so a session having actually started counts as proof too.
        val penReady = Prefs.penWorked(this) || imm.isStylusHandwritingAvailable

        fun mark(ok: Boolean) = if (ok) "[✓]" else "[ ]"
        health.text = buildString {
            appendLine("${mark(enabled)} Keyboard enabled")
            appendLine("${mark(active)} Penscribe is the active keyboard")
            append("${mark(penReady)} Pen writing in text fields works")
            if (active && !penReady) {
                append("\n\nWrite in the Try it box below to check. ")
                append("If no ink appears, see the README.")
            }
        }
    }
}
