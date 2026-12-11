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
import com.blackcore.callstar.data.AppPrefs
import com.blackcore.callstar.data.Rating
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ★중요 다시 알림(후속 조치 리마인더). 기본 꺼짐.
 *
 * ★중요로 표시한 '최근' 통화(통화 후 12시간 이내)에 대해, 설정한 시간 뒤
 * "아까 중요 통화 · 처리하셨나요?" 알림을 한 번 보낸다.
 * - 오래된 통화를 몰아서 ★로 바꿀 때 알림이 쏟아지지 않게 최근 통화만.
 * - 자동 중요 표시(등록 번호/이름)는 사용자가 직접 고른 게 아니라서 제외.
 * - 그 사이 ★를 해제하거나 지우면 보내지 않는다.
 */
object ImportantReminder {

    private const val TAG = "CallStar/Remind"
    private const val CHANNEL = "important_reminder"
    private const val PREF = "important_reminder"
    private const val K_PENDING = "pending"
    const val ACTION_FIRE = "com.blackcore.callstar.REMIND_FIRE"
    private const val RECENT_SEC = 12 * 3600L

    /** 설정 선택지(분). 0 = 끔. */
    /** 끔 · 10~50분(10분 단위) · 1~24시간(1시간 단위) */
    val CHOICES = listOf(0) + (1..5).map { it * 10 } + (1..24).map { it * 60 }
    fun label(min: Int) = when {
        min <= 0 -> "끔"
        min < 60 -> "${min}분 뒤"
        else -> "${min / 60}시간 뒤"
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

    /** ★중요 저장 직후 호출(IO 스레드). 조건이 맞으면 예약. */
    fun onMarkedKeep(context: Context, id: Long) {
        val app = context.applicationContext
        val min = AppPrefs.remindMinutes(app)
        if (min <= 0) return
        val call = callTimeSec(app, id) ?: return
        val now = System.currentTimeMillis()
        if (now / 1000 - call > RECENT_SEC) return
        val list = load(app).filterNot { it.id == id } + Item(id, now + min * 60_000L)
        save(app, list)
        reschedule(app)
    }

    /** ★ 해제·삭제 시 예약 취소. */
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
        // 정확 알람 권한이 있으면 정시에, 없으면 5분 창 안에서(권한 요청 없이). 기본 방식은 20분 넘게 밀릴 수 있어서.
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pi)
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
                    val r = db.ratingDao().ratingFor(item.id)
                    if (r != Rating.KEEP) return@forEach          // 그 사이 해제됨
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
            NotificationChannel(CHANNEL, "★중요 다시 알림", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "★중요로 표시한 통화를 정해 둔 시간 뒤 한 번 더 알려 줘요"
            }
        )
        val at = callSec?.let { SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(it * 1000)) }
        val open = PendingIntent.getActivity(
            c, (7400 + id % 1000).toInt(),
            Intent(c, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rating)
            .setContentTitle("★ 아까 중요 통화 · $who")
            .setContentText((if (at != null) "$at 통화 · " else "") + "처리하셨나요? 탭해서 다시 들어 보세요")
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
