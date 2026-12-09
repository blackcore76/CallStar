package com.blackcore.callstar

import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import com.blackcore.callstar.data.AppDatabase
import com.blackcore.callstar.data.BackupManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 통화녹음 파일 이름 바꾸기.
 *
 * 갤럭시 통화녹음 파일은 다른 앱(전화) 소유라, 바꾸기 전에 시스템 "수정 허용" 확인
 * (MediaStore.createWriteRequest)을 거친다. 미디어 관리 권한이 있으면 시스템이 묻지 않는다.
 * 이름을 바꾸면 ★/△ 기록·백업본·알림 대기열의 이름도 같이 맞춰서 표시가 사라지지 않게 한다.
 */
object FileRename {

    private const val TAG = "CallStar/Rename"
    private val BAD = Regex("[\\\\/:*?\"<>|\\n\\r\\t]")
    // 파일명 끝의 _YYMMDD_HHMMSS (날짜·시각)
    private val DATE_TAIL = Regex("_\\d{6,8}_\\d{6}$")

    /** "이름.m4a" → ("이름", ".m4a") */
    fun split(displayName: String): Pair<String, String> {
        val dot = displayName.lastIndexOf('.')
        return if (dot > 0) displayName.substring(0, dot) to displayName.substring(dot)
        else displayName to ""
    }

    /**
     * 처음 입력칸에서 미리 선택해 둘 범위: 날짜·시각 꼬리 앞부분(상대 이름/번호).
     * 그냥 입력하면 앞부분만 바뀌고 날짜·시각은 남는다. 지우고 싶으면 지우면 된다.
     */
    fun labelRange(base: String): IntRange {
        val m = DATE_TAIL.find(base)
        val end = m?.range?.first ?: base.length
        return 0 until end
    }

    /** 입력값 검사. 문제 없으면 null, 있으면 안내 문구. */
    fun problem(newBase: String): String? {
        val t = newBase.trim()
        return when {
            t.isEmpty() -> "이름을 입력해 주세요"
            BAD.containsMatchIn(t) -> "\\ / : * ? \" < > | 는 쓸 수 없어요"
            t.startsWith(".") -> "점(.)으로 시작할 수 없어요"
            t.length > 100 -> "100자 이내로 써 주세요"
            else -> null
        }
    }

    /** 지금 MediaStore 상의 이름(없으면 null). */
    fun currentName(context: Context, id: Long): String? = try {
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID}=?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(id.toString()))
        }
        context.contentResolver.query(
            CallRecordingFinder.collection(), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), args, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (e: Exception) { null }

    /** 같은 폴더에 같은 이름이 이미 있는지. */
    fun exists(context: Context, rec: CallRecording, newName: String): Boolean =
        CallRecordingFinder.queryCallRecordings(context).any {
            it.id != rec.id && it.relativePath == rec.relativePath && it.displayName.equals(newName, ignoreCase = true)
        }

    sealed class Result {
        object Ok : Result()
        data class Fail(val msg: String) : Result()
    }

    /** 수정 허용을 받은 뒤 실제로 이름을 바꾼다(IO). */
    suspend fun apply(context: Context, rec: CallRecording, newName: String): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        try {
            if (exists(app, rec, newName)) return@withContext Result.Fail("같은 이름의 통화가 이미 있어요")
            val n = app.contentResolver.update(
                rec.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null,
            )
            if (n <= 0) return@withContext Result.Fail("이름을 바꾸지 못했어요")
            val actual = currentName(app, rec.id) ?: newName
            AppDatabase.get(app).ratingDao().rename(rec.id, actual)
            BackupManager.renameBackup(app, rec.displayName, actual)
            NotificationHelper.rename(app, rec.id, actual)
            Log.d(TAG, "이름 변경: ${rec.displayName} → $actual")
            Result.Ok
        } catch (e: Exception) {
            Log.e(TAG, "이름 변경 실패", e)
            Result.Fail("이름을 바꾸지 못했어요 (${e.javaClass.simpleName})")
        }
    }
}
