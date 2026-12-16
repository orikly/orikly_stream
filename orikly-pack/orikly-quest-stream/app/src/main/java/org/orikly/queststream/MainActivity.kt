package org.orikly.queststream

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Экран на очках (по-испански). Разметка в коде, чтобы не тащить ресурсы. */
class MainActivity : Activity() {

    private lateinit var nameView: TextView
    private lateinit var addressView: TextView
    private lateinit var statusView: TextView
    private lateinit var diagView: TextView
    private lateinit var button: Button
    private lateinit var stopButton: Button
    private val ui = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        fun text(size: Float, bold: Boolean = false) = TextView(this).apply {
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, pad / 3, 0, pad / 3)
        }

        nameView = text(26f, bold = true)
        addressView = text(20f)
        statusView = text(20f)
        diagView = text(16f).apply { alpha = 0.7f }
        button = Button(this).apply {
            textSize = 22f
            setOnClickListener { onButton() }
        }
        // Остановка — только с паролем учителя (StopPassword, 0.6.0). Видна, пока стрим идёт.
        stopButton = Button(this).apply {
            textSize = 18f
            setOnClickListener { StopPassword.ask(this@MainActivity) { CaptureService.stop(this@MainActivity); refresh() } }
        }
        // Подсказку про «Pantalla completa / Empezar» убрали (0.5.7): с ADB PROJECT_MEDIA окна выбора нет.
        val keyView = text(14f).apply {
            text = "Clave de acceso: incluida en la app · versión ${BuildConfig.VERSION_NAME}"
            alpha = 0.6f
        }

        // Версия — сразу под именем, кнопка — до длинной диагностики; всё прокручивается, ничего не обрезается.
        setContentView(android.widget.ScrollView(this).apply {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(pad, pad, pad, pad)
                addView(nameView)
                addView(keyView)
                addView(addressView)
                addView(statusView)
                addView(button)
                addView(stopButton)
                addView(diagView)
            })
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    override fun onResume() {
        super.onResume()
        // Служба автоперезапуска (если ADB-разрешения уже выданы): ждёт выхода очков из сна.
        WakeService.start(this)
        ui.post(refresher)
    }

    /**
     * Окно не должно оставаться перед глазами (0.6.2): открыли меню Meta, игру или другое приложение — окно
     * закрывается сразу. На Quest меню Meta только ставит окно на паузу (оно остаётся видно за меню), поэтому
     * закрываем в onPause, а не в onStop. Окно пароля («Detener») паузы не вызывает. Стрим идёт дальше:
     * он живёт в CaptureService, а не в окне. Открыть окно снова — из библиотеки.
     */
    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
        if (!awaitingCapture && !isChangingConfigurations) finish()
    }

    /** Ждём ответ окна захвата («Iniciar» / «Reiniciar»): в это время окно не закрываем. */
    private var awaitingCapture = false

    /**
     * После «Iniciar» / «Reiniciar» — закрыть окно и вернуть ученика в приложение, где он был до этого
     * (игру урока; его знает AppWatcher). Игры не было или она закрыта — просто закрыть окно.
     */
    private fun closeAndReturn() {
        val pkg = AppWatcher.pkg
        finish()
        if (pkg != null && AppWatcher.state != "closed") {
            packageManager.getLaunchIntentForPackage(pkg)?.let { li ->
                runCatching { startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }

    /**
     * «Iniciar» (стрим стоит) и «Reiniciar» (стрим идёт, 0.6.0) — одно и то же действие: новое разрешение на захват.
     * Если стрим идёт, CaptureService сам закрывает старое соединение, захват и кодировщик и начинает заново.
     * С ADB PROJECT_MEDIA окна подтверждения нет. Остановка — отдельной кнопкой с паролем.
     */
    private fun onButton() {
        // Каждый раз новое согласие: токен MediaProjection одноразовый.
        val mpm = getSystemService(MediaProjectionManager::class.java)
        awaitingCapture = true
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Activity API без androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        awaitingCapture = false
        if (resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, resultCode, data)
            WakeService.start(this)
            // Один раз на очках: разрешение «Доступ к истории использования» — чтобы учитель видел, в каком приложении ученик.
            if (!AppWatcher.checkAccess(this)) openUsageAccessSettings()
            // Стрим (пере)запущен — окно уходит на второй план, ученик возвращается в игру.
            else ui.postDelayed({ if (!isFinishing) closeAndReturn() }, 800)
        } else {
            StreamState.status = StreamState.Status.ERROR
            StreamState.errorText = "Permiso denegado"
        }
        refresh()
    }

    private fun openUsageAccessSettings() {
        val action = android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS
        val tries = listOf(
            Intent(action, android.net.Uri.parse("package:$packageName")), // сразу наше приложение (Android 10+)
            Intent(action),
        )
        for (i in tries) {
            if (runCatching { startActivity(i) }.isSuccess) return
        }
        usageAccessMissing = true
    }

    private var usageAccessMissing = false

    private fun refresh() {
        nameView.text = DeviceInfo.name(this)
        val ip = DeviceInfo.ip(this)
        addressView.text = if (ip != null) "IP: $ip" else "Sin conexión Wi-Fi"
        if (BuildConfig.RELAY_URL.isNotBlank()) {
            val relay = when (StreamState.relayState) {
                "connected" -> if (StreamState.relayWant) "conectado · enviando" else "conectado"
                "connecting", "reconnecting" -> "conectando…"
                else -> "inactivo"
            }
            addressView.append("\nServidor: $relay")
        }
        val st = StreamState
        statusView.text = when (st.status) {
            StreamState.Status.IDLE -> "Estado: detenido"
            StreamState.Status.RUNNING -> if (st.encWidth > 0)
                "Estado: transmitiendo · H.264 %dx%d · %.0f fps · %d kbit/s"
                    .format(st.encWidth, st.encHeight, st.encFps, st.currentBitrate() / 1000)
            else "Estado: listo · nadie está mirando"
            StreamState.Status.STOPPED -> "Estado: detenido por el sistema. Pulsa «Iniciar» de nuevo."
            StreamState.Status.ERROR -> "Estado: error — ${st.errorText ?: "desconocido"}"
        }
        // Диагностика: «codificador» — кадры/с из кодировщика, «enviados» — кадры/с, ушедшие на ноутбук.
        diagView.text = if (st.status == StreamState.Status.RUNNING)
            "Diagnóstico: codificador %.1f fps · enviados %.1f de %d fps · respuesta %d ms · %s · pantalla %dx%d %d Hz"
                .format(st.encFps, st.relaySentFps, st.targetFps, st.relayRttMs, st.encoderName.ifEmpty { "—" },
                    st.sourceWidth, st.sourceHeight, Math.round(st.displayHz))
        else ""
        val app = AppWatcher.label?.let { "$it (${AppWatcher.state}, último evento: ${AppWatcher.lastEvent})" } ?: "—"
        diagView.append(
            (if (diagView.text.isEmpty()) "" else "\n") +
                when {
                    AppWatcher.checkAccess(this) -> "Aplicación: $app"
                    usageAccessMissing -> "Acceso de uso: no disponible en este dispositivo"
                    else -> "Acceso de uso: no concedido (se pedirá al pulsar «Iniciar»)"
                } +
                "\nReinicio automático (encendido / reposo): " + autoRestartText() +
                "\nVoz del profesor: " + voiceText() +
                "\nN.º de serie: " + DeviceInfo.serials.entries.joinToString(" · ") { "${it.key}=${it.value}" }
        )
        val running = st.status == StreamState.Status.RUNNING
        button.text = if (running) "Reiniciar transmisión" else "Iniciar transmisión"
        stopButton.visibility = if (running) android.view.View.VISIBLE else android.view.View.GONE
        stopButton.isEnabled = StopPassword.configured()
        stopButton.text = if (StopPassword.configured()) "Detener transmisión (contraseña del profesor)"
            else "Detener: no disponible (la app no tiene contraseña)"
    }

    /** Голос учителя (VoicePlayer): когда звучал последний раз. */
    private fun voiceText(): String {
        val at = VoicePlayer.lastVoiceAt
        if (at == 0L) return "—"
        val s = (android.os.SystemClock.elapsedRealtime() - at) / 1000
        return if (s < 2) "sonando ahora" else "hace $s s"
    }

    /** Работает ли автоперезапуск; если нет — какой ADB-команды не хватает. */
    private fun autoRestartText(): String {
        val missing = buildList {
            if (!AutoRestart.hasCaptureGrant(this@MainActivity)) add("PROJECT_MEDIA")
            if (!AutoRestart.hasWindowGrant(this@MainActivity)) add("SYSTEM_ALERT_WINDOW")
        }
        val battery = if (AutoRestart.hasBatteryGrant(this)) "" else " · falta deviceidle (ADB)"
        val last = AutoRestart.lastInfo.let { if (it.isEmpty()) "" else " · último: $it" }
        return when {
            missing.isNotEmpty() -> "no — falta permiso ADB: " + missing.joinToString(", ") + battery
            else -> "activo$battery$last"
        }
    }

    companion object {
        private const val REQ_CAPTURE = 1
        private const val REQ_NOTIF = 2
    }
}
