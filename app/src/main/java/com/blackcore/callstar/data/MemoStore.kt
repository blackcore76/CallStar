package com.blackcore.callstar.data

import android.content.Context
import com.blackcore.callstar.CallRecording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 통화 메모(제목).
 * - 원본 파일 이름은 절대 바꾸지 않는다(전화 앱 통화 기록의 녹음 연결 유지).
 * - ★중요 백업본에는 메모를 파일 이름으로 붙인다: "메모_YYMMDD_HHMMSS.m4a".
 */
object MemoStore {

    const val MAX_LEN = 60
    private val BAD = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val DATE_TAIL = Regex("_\\d{6,8}_\\d{6}$")

    /** 백업 파일 이름: 메모가 있으면 "메모_날짜_시각.확장자", 없으면 원본 이름. */
    fun backupName(originalName: String, memo: String?): String {
        val m = memo?.let { BAD.replace(it, " ").replace(Regex("\\s+"), " ").trim().trimStart('.') }
        if (m.isNullOrEmpty()) return originalName
        val dot = originalName.lastIndexOf('.')
        val base = if (dot > 0) originalName.substring(0, dot) else originalName
        val ext = if (dot > 0) originalName.substring(dot) else ""
        val tail = DATE_TAIL.find(base)?.value ?: ""
        return m + tail + ext
    }

    suspend fun get(context: Context, rec: CallRecording): String? = withContext(Dispatchers.IO) {
        AppDatabase.get(context).memoDao().get(rec.id)
            ?.takeIf { it.displayName == rec.displayName }?.memo
    }

    /**
     * 메모 저장(빈 값이면 삭제). 백업본이 있으면 새 이름으로 맞춰 백업함에서도 메모로 보이게 한다.
     */
    suspend fun set(context: Context, rec: CallRecording, memo: String) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val dao = AppDatabase.get(app).memoDao()
        val old = dao.get(rec.id)?.takeIf { it.displayName == rec.displayName }?.memo
        val clean = memo.replace(Regex("\\s+"), " ").trim().take(MAX_LEN)
        if (clean.isEmpty()) dao.deleteByIds(listOf(rec.id))
        else dao.upsert(MemoEntity(rec.id, rec.displayName, clean, System.currentTimeMillis()))
        val from = backupName(rec.displayName, old)
        val to = backupName(rec.displayName, clean.ifEmpty { null })
        if (from != to) BackupManager.renameBackup(app, from, to)
    }

    /** 백업 파일 이름 → 원본 이름 (메모로 이름 붙은 백업본의 원본 찾기용). */
    suspend fun originalNameForBackup(context: Context, backupFileName: String): String? = withContext(Dispatchers.IO) {
        AppDatabase.get(context).memoDao().getAllOnce()
            .firstOrNull { backupName(it.displayName, it.memo) == backupFileName }?.displayName
    }
}
