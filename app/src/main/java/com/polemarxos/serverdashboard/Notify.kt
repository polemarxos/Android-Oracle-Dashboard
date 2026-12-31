package com.polemarxos.serverdashboard

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.polemarxos.serverdashboard.core.Event
import com.polemarxos.serverdashboard.core.Kind

object Notify {
    const val PROBLEMS = "problems"
    const val SOLVED = "solved"
    private val news = setOf(Kind.REBOOT, Kind.RESTARTED)

    fun channels(raw: Context) {
        val c = localized(raw)
        c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(PROBLEMS, c.getString(R.string.ch_problems), NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(SOLVED, c.getString(R.string.ch_solved), NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }

    /** In the background the process does not know the language chosen inside the app on older Android versions. */
    fun localized(c: Context): Context = runCatching { ContextCompat.getContextForLanguage(c) }.getOrDefault(c)

    fun allowed(c: Context) = (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(c).areNotificationsEnabled() &&
        NotificationManagerCompat.from(c).getNotificationChannel(PROBLEMS)?.importance != NotificationManager.IMPORTANCE_NONE

    /** A solved problem takes the place of its own notification. */
    fun show(raw: Context, events: List<Event>) {
        val c = localized(raw)
        for (e in events) post(c, e.server + "/" + e.key, e.name + ": " + Words.title(c, e), Words.detail(c, e), if (e.problem) PROBLEMS else SOLVED, e.problem && e.kind !in news, e.server)
    }

    fun test(raw: Context) { val c = localized(raw); post(c, "test", c.getString(R.string.test_title), c.getString(R.string.test_text), PROBLEMS, false, "") }

    private fun post(c: Context, tag: String, title: String, text: String?, channel: String, alarm: Boolean, server: String) {
        if (!allowed(c)) return
        val open = PendingIntent.getActivity(c, tag.hashCode(), Intent(c, MainActivity::class.java).putExtra("server", server).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setAutoCancel(true).setContentIntent(open)
            .setColor(if (alarm) 0xFFD1242F.toInt() else 0xFF1C6FD0.toInt()).setPriority(if (channel == PROBLEMS) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (alarm) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
        if (text != null) b.setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
        try { NotificationManagerCompat.from(c).notify(tag, 1, b.build()) } catch (_: SecurityException) {}
    }

    fun clear(c: Context) = c.getSystemService(NotificationManager::class.java).cancelAll()

    fun forget(c: Context, server: String) {
        val m = c.getSystemService(NotificationManager::class.java)
        m.activeNotifications.filter { it.tag?.startsWith("$server/") == true }.forEach { m.cancel(it.tag, it.id) }
    }
}
