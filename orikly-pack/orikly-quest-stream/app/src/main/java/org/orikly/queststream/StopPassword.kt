package org.orikly.queststream

import android.app.Activity
import android.app.AlertDialog
import android.os.SystemClock
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/**
 * Пароль учителя на остановку стрима (0.6.0): «Detener transmisión» на очках работает только с ним.
 * Пароль задаётся при сборке (секрет GitHub APP_LOCK_PASSWORD), в APK лежит только SHA-256 от соли + пароля.
 * Нет пароля в сборке — остановить стрим на очках нельзя совсем.
 * 3 неверных пароля подряд → 30 с пароль не принимается (подбирать долго).
 */
object StopPassword {
    /** Соль хэша — та же строка, что в app/build.gradle.kts. */
    private const val SALT = "org.orikly.queststream:"
    private const val MAX_WRONG = 3
    private const val LOCKOUT_MS = 30_000L

    private var wrong = 0
    private var lockedUntil = 0L

    fun configured() = BuildConfig.LOCK_PASSWORD_SHA256.isNotBlank()

    fun check(p: String) = sha256(SALT + p).equals(BuildConfig.LOCK_PASSWORD_SHA256, ignoreCase = true)

    fun sha256(s: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** Спросить пароль; верный — [onOk]. */
    fun ask(a: Activity, onOk: () -> Unit) {
        if (!configured()) {
            toast(a, "No se puede detener: la app se compiló sin contraseña del profesor.")
            return
        }
        val left = lockedUntil - SystemClock.elapsedRealtime()
        if (left > 0) {
            toast(a, "Demasiados intentos. Espera ${left / 1000 + 1} s.")
            return
        }
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val input = EditText(a).apply {
            textSize = 20f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Contraseña del profesor"
            setSingleLine()
        }
        val box = FrameLayout(a).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        AlertDialog.Builder(a)
            .setTitle("Detener transmisión")
            .setMessage("Solo el profesor puede detener la transmisión.")
            .setView(box)
            .setPositiveButton("Detener") { _, _ ->
                if (check(input.text.toString())) {
                    wrong = 0
                    onOk()
                } else {
                    wrong++
                    if (wrong >= MAX_WRONG) {
                        wrong = 0
                        lockedUntil = SystemClock.elapsedRealtime() + LOCKOUT_MS
                        toast(a, "Contraseña incorrecta. Espera 30 s.")
                    } else {
                        toast(a, "Contraseña incorrecta.")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun toast(a: Activity, text: String) = Toast.makeText(a, text, Toast.LENGTH_LONG).show()
}
