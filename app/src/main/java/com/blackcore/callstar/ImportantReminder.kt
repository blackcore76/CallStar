package com.blackcore.callstar

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.blackcore.callstar.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 통화별 다시 알림(리마인더). 목록에서 통화를 눌러 "N시간 M분 뒤"를 고르면
 * 그때 "다시 확인할 통화 · 처리하셨나요?" 알림을 한 번 보낸다.
 * ★중요 여부와 상관없이 고른 통화에만. 통화를 지우면 예약도 사라진다.
 */
object ImportantReminder {

    private const val TAG = "CallStar/Remind"
    private const val CHANNEL = "important_reminder"
    private const val PREF = "important_reminder"
    private const val K_PENDING = "pending"
    const val ACTION_FIRE = "com.blackcore.callstar.REMIND_FIRE"

    val HOURS = (0..24).toList()
    val MINUTES = listOf(0, 10, 20, 30, 40, 50)

    /** "8시간 30분" / "40분" */
    fun spanLabel(totalMin: Int): String {
        val h = totalMin / 60; val m = totalMin % 60
        return listOfNotNull(if (h > 0) "${h}시간" else null, if (m > 0 || h == 0) "${m}분" else null).joinToString(" ")
    }

    private data class Item(val id: Long, val due: Long)

    private fun sp(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun load(c: Context): MutableList<Item> = try {
        val a = JSONArray(sp(c).getString(K_PENDING, "[]"))
        MutableList(a.length()) { i -> a.getJSONObject(i).let { Item(it.getLong("id"), it.getLong("due")) } }
    } catch (e: Exception) { mutableListOf() }
    private fun save(c: Context, list: List<Item>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("id", it.id).put("due", it.due)) }
        sp(c).edit().putString(K_PENDING, a.toString()).apply()
    }

    private fun callTimeSec(c: Context, id: Long): Long? = try {
        c.contentResolver.query(
            ContentUris.withAppendedId(CallRecordingFinder.collection(), id),
            arrayOf(MediaStore.MediaColumns.DATE_MODIFIED), null, null, null,
        )?.use { if (it.moveToFirst()) it.getLong(0) else null }
    } catch (e: Exception) { null }

    /** 이 통화를 지금부터 minutes 분 뒤에 알림. 0 이하면 취소. */
    fun set(context: Context, id: Long, minutes: Int) {
        val app = context.applicationContext
        val rest = load(app).filterNot { it.id == id }
        save(app, if (minutes > 0) rest + Item(id, System.currentTimeMillis() + minutes * 60_000L) else rest)
        reschedule(app)
    }

    /** 예약된 통화 id → 알림 시각(ms) */
    fun dueMap(context: Context): Map<Long, Long> = load(context.applicationContext).associate { it.id to it.due }

    /** 삭제 시 예약 취소. */
    fun cancel(context: Context, ids: Collection<Long>) {
        val app = context.applicationContext
        val cur = load(app)
        val left = cur.filterNot { it.id in ids }
        if (left.size != cur.size) { save(app, left); reschedule(app) }
    }

    private fun alarmPi(c: Context) = PendingIntent.getBroadcast(
        c, 7301, Intent(c, ImportantReminderReceiver::class.java).setAction(ACTION_FIRE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** 가장 이른 예약 하나로 알람을 맞춘다(없으면 취소). */
    fun reschedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmPi(context)
        am.cancel(pi)
        val next = load(context).minOfOrNull { it.due } ?: return
        val at = maxOf(next, System.currentTimeMillis() + 1000)
        // '알람 및 리마인더' 허용 → 정한 시각에(잠든 폰도 깨움).
        // 미허용 → 잠든 상태에서도 울리는 방식(몇 분 늦을 수 있음). setWindow 는 도즈 중 안 울리고 삼성에서 사라지는 경우가 있었음.
        if (canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** 정확 알람 가능 여부(안드 12 미만은 항상 가능) */
    fun canExact(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 31) return true
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    /** '알람 및 리마인더' 허용 화면 */
    fun exactSettingsIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .setData(android.net.Uri.parse("package:" + context.packageName))

    /** 앱을 열었을 때: 시간이 지났는데 아직 안 울린 게 있으면 바로 알림(놓침 방지) + 다시 예약 */
    fun catchUp(context: Context) {
        val app = context.applicationContext
        if (load(app).any { it.due <= System.currentTimeMillis() }) fire(app) else reschedule(app)
    }

    /** 때가 된 것들을 알리고 다음 예약. */
    fun fire(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val all = load(app)
        val (due, later) = all.partition { it.due <= now + 30_000 }
        save(app, later)
        if (due.isNotEmpty() && NotificationHelper.canPost(app)) {
            val db = AppDatabase.get(app)
            runBlocking {
                due.forEach { item ->
                    val name = CallRecordingFinder.currentName(app, item.id) ?: return@forEach   // 지워짐
                    val memo = db.memoDao().get(item.id)?.takeIf { it.displayName == name }?.memo
                    show(app, item.id, memo ?: AutoMarkRules.callerLabel(name), callTimeSec(app, item.id))
                }
            }
        }
        reschedule(app)
    }

    private fun show(c: Context, id: Long, who: String, callSec: Long?) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "통화 다시 알림", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "목록에서 다시 알림을 정해 둔 통화를 그 시간에 알려 줘요"
            }
        )
        val at = callSec?.let { SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(it * 1000)) }
        val open = PendingIntent.getActivity(
            c, (7400 + id % 1000).toInt(),
            Intent(c, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_REMIND_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rating)
            .setContentTitle("⏰ 다시 알림 · $who")
            .setContentText("처리하셨나요?" + (if (at != null) " ($at 통화)" else ""))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try { NotificationManagerCompat.from(c).notify((20_000 + id % 100_000).toInt(), n) } catch (_: SecurityException) {}
        Log.d(TAG, "다시 알림: id=$id")
    }
}

class ImportantReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ImportantReminder.ACTION_FIRE) return
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try { ImportantReminder.fire(app) } catch (e: Exception) { Log.e("CallStar/Remind", "오류", e) }
            finally { pending.finish() }
        }.start()
    }
}
