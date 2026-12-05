package com.blackcore.callstar

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

/**
 * 완전 삭제 3일 전 안내.
 *
 * 휴지통(30일 보관)에 있는 통화녹음 중 3일 안에 시스템이 완전 삭제할 것이 있으면
 * "N건이 곧 완전히 삭제돼요" 알림을 한 번 띄운다(같은 파일은 다시 알리지 않음).
 * 휴지통에 통화가 있는 동안만 매일 저녁 7시 무렵 확인하고, 비면 예약을 멈춘다.
 * 앱 시작·휴지통 이동 직후·재부팅/업데이트 때 다시 예약한다.
 * 앱을 열 때도 한 번 확인한다(제조사 절전으로 저녁 알람이 밀려도 놓치지 않게).
 */
object TrashNotice {

    private const val TAG = "CallStar/TrashNotice"
    private const val CHANNEL = "auto_clean"          // 자동 정리와 같은 채널
    private const val NOTIF_ID = 1005
    const val ACTION_CHECK = "com.blackcore.callstar.TRASH_CHECK"
    const val WARN_MS = 3 * 24 * 3_600_000L
    private const val CHECK_HOUR = 19
    private const val PREF = "trash_notice"
    private const val K_NOTIFIED = "notified_ids"

    data class Item(val id: Long, val name: String, val size: Long, val expiresMs: Long)

    /** 휴지통에 있는 통화녹음(통화 폴더만). */
    fun trashed(context: Context): List<Item> {
        val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }
        val out = ArrayList<Item>()
        try {
            context.contentResolver.query(
                AutoClean.COLLECTION,
                arrayOf(
                    MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.RELATIVE_PATH,
                ),
                args, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val path = (c.getString(4) ?: "").lowercase()
                    if (listOf("recordings/call/", "sounds/call/", "call/").none { path.startsWith(it) }) continue
                    out += Item(c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getLong(3) * 1000L)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "휴지통 조회 실패", e)
        }
        return out
    }

    private fun alarmIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context, 7002,
            Intent(context, TrashNoticeReceiver::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** 휴지통에 통화가 있으면 다음 저녁 7시 무렵 확인 예약, 없으면 예약 취소. 백그라운드 스레드에서 호출. */
    fun reschedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context)
        am.cancel(pi)
        val list = trashed(context)
        forgetGone(context, list)
        if (list.isEmpty()) return
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, CHECK_HOUR); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
    }

    /** 어디서든 부르기 쉬운 비동기 버전. checkNow=true면 바로 한 번 확인도 한다(앱을 열 때). */
    fun rescheduleAsync(context: Context, checkNow: Boolean = false) {
        val app = context.applicationContext
        Thread {
            try {
                if (checkNow) check(app)
                reschedule(app)
            } catch (e: Exception) { Log.e(TAG, "예약 실패", e) }
        }.start()
    }

    /** 3일 안에 완전 삭제될 것 중 아직 안 알린 것이 있으면 알림. */
    fun check(context: Context, now: Long = System.currentTimeMillis()) {
        val list = trashed(context)
        val notified = notifiedIds(context)
        val soon = list.filter { it.expiresMs in (now + 1)..(now + WARN_MS) }
        val fresh = soon.filter { it.id !in notified }
        if (fresh.isNotEmpty() && NotificationHelper.canPost(context)) {
            show(context, soon)
            saveNotified(context, notified + fresh.map { it.id })
        }
    }

    private fun show(context: Context, soon: List<Item>) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "자동 정리", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "정리후보 통화를 휴지통으로 옮긴 결과 알림"
                setShowBadge(false)
            }
        )
        val first = soon.minOf { it.expiresMs }
        val days = ((first - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
        val whenText = if (days <= 0) "오늘 안에" else "${days + 1}일 안에"
        val title = "정리된 통화 ${soon.size}건이 $whenText 완전히 삭제돼요"
        val text = "필요한 통화가 있으면 지금 되살려 주세요. 완전히 삭제되면 누구도 되살릴 수 없어요. 탭해서 확인"
        val open = PendingIntent.getActivity(
            context, 7103,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_TRASH, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rating)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(context).notify(NOTIF_ID, n) } catch (_: SecurityException) {}
    }

    private fun sp(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun notifiedIds(c: Context): Set<Long> =
        sp(c).getStringSet(K_NOTIFIED, emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
    private fun saveNotified(c: Context, ids: Set<Long>) =
        sp(c).edit().putStringSet(K_NOTIFIED, ids.map { it.toString() }.toSet()).apply()

    /** 휴지통에서 사라진(되살렸거나 완전 삭제된) 파일은 기록에서 뺀다. */
    private fun forgetGone(c: Context, list: List<Item>) {
        val present = list.map { it.id }.toSet()
        val cur = notifiedIds(c)
        val keep = cur.filter { it in present }.toSet()
        if (keep.size != cur.size) saveNotified(c, keep)
    }
}

/** 매일 저녁 확인 알람 수신. */
class TrashNoticeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TrashNotice.ACTION_CHECK) return
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                TrashNotice.check(app)
            } catch (e: Exception) {
                Log.e("CallStar/TrashNotice", "확인 오류", e)
            } finally {
                try { TrashNotice.reschedule(app) } catch (_: Exception) {}
                pending.finish()
            }
        }.start()
    }
}
