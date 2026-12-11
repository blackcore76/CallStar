package com.blackcore.callstar.data

import android.content.Context
import com.blackcore.callstar.CallRecording
import com.blackcore.callstar.CallRecordingFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 목록 한 줄: 통화녹음 + (있으면) 별점 */
data class CallRow(
    val recording: CallRecording,
    val rating: Int?,   // null = 미평가
    val memo: String? = null,   // 통화서랍 안에만 저장한 제목
)

object CallListRepository {

    /**
     * 통화녹음 목록 + 별점 결합.
     * 로드 시 DB의 별점 중 현재 MediaStore 에 없는 _ID(사라진 파일)는 정리한다(재매칭).
     */
    suspend fun load(context: Context): List<CallRow> = withContext(Dispatchers.IO) {
        val recs = CallRecordingFinder.queryCallRecordings(context)   // 전체, 최신순
        val dao = AppDatabase.get(context).ratingDao()
        val all = dao.getAllOnce()

        // 재매칭: 현재 파일 목록에 없거나, 번호는 같은데 이름이 다른(=다른 파일) 별점 행 제거.
        // 폰 업데이트·기기 이전·미디어 저장소 초기화로 MediaStore 번호가 새로 매겨지면
        // 예전 표시가 엉뚱한 통화를 가리킬 수 있어서, 이름까지 같아야 같은 파일로 본다.
        val nameById = recs.associate { it.id to it.displayName }
        val stale = all.filter { !sameFile(it, nameById[it.mediastoreId]) }.map { it.mediastoreId }
        if (stale.isNotEmpty()) dao.deleteByIds(stale)
        val ratings = all.filter { it.mediastoreId !in stale.toHashSet() }
            .associate { it.mediastoreId to it.rating }

        // 메모: 이름이 다르면(다른 파일) 지우고, 목록·휴지통 어디에도 없으면(완전 삭제) 지운다.
        // 휴지통에 있는 동안은 남겨 둬서 되살리면 메모도 돌아온다.
        val memoDao = AppDatabase.get(context).memoDao()
        val memos = memoDao.getAllOnce()
        val trashed = com.blackcore.callstar.TrashNotice.trashed(context).associate { it.id to it.name }
        val staleMemo = memos.filter { m ->
            val cur = nameById[m.mediastoreId] ?: trashed[m.mediastoreId]
            cur == null || cur != m.displayName
        }.map { it.mediastoreId }
        if (staleMemo.isNotEmpty()) memoDao.deleteByIds(staleMemo)
        val memoById = memos.filter { it.mediastoreId !in staleMemo.toHashSet() }
            .associate { it.mediastoreId to it.memo }

        recs.map { CallRow(it, ratings[it.id], memoById[it.id]) }
    }

    /**
     * 저장된 표시가 지금 그 번호의 파일과 같은 파일인지.
     * 이름이 비어 있는 옛 기록은 목록 표시용으로만 인정한다(자동 정리는 따로 더 엄격히 거른다).
     */
    fun sameFile(r: RatingEntity, currentName: String?): Boolean =
        currentName != null && (r.displayName.isBlank() || r.displayName == currentName)

    /** 삭제 확정 후 DB 별점도 정리 (MediaStore 에서 사라지면 다음 load 에서도 정리되지만 즉시 반영) */
    suspend fun forgetRatings(context: Context, ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) AppDatabase.get(context).ratingDao().deleteByIds(ids)
        com.blackcore.callstar.ImportantReminder.cancel(context, ids)
    }
}
