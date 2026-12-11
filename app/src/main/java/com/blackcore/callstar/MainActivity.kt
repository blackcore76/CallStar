package com.blackcore.callstar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.blackcore.callstar.data.AppPrefs
import com.blackcore.callstar.data.MemoStore
import com.blackcore.callstar.data.CallListRepository
import com.blackcore.callstar.data.CallRow
import com.blackcore.callstar.data.Rating
import com.blackcore.callstar.data.RatingStore
import com.blackcore.callstar.ui.CallStarTheme
import com.blackcore.callstar.ui.DeleteRed
import com.blackcore.callstar.ui.LaterGray
import com.blackcore.callstar.ui.StarGold
import com.blackcore.callstar.ui.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    // 알림에서 눌러 진입한 순간을 알리는 시그널(값이 바뀌면 목록에서 대기 통화 강조).
    private val fromNotiSignal = mutableStateOf(0L)
    // 자동 정리 결과 알림에서 진입 → "정리된 통화" 화면 열기
    private val openTrashSignal = mutableStateOf(0L)
    // 다시 알림에서 진입 → (통화 id, 시각)
    private val remindSignal = mutableStateOf(0L to 0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        maybeSignalFromNoti(intent)
        setContent {
            val ctx = LocalContext.current
            var themeMode by remember { mutableStateOf(ThemeMode.fromKey(AppPrefs.themeModeKey(ctx))) }
            CallStarTheme(themeMode) {
                Surface(Modifier.fillMaxSize()) {
                    Scaffold { inner ->
                        CallStarApp(
                            modifier = Modifier.padding(inner),
                            themeMode = themeMode,
                            onThemeChange = { m ->
                                themeMode = m
                                AppPrefs.setThemeModeKey(ctx, m.key)
                            },
                            fromNotiSignal = fromNotiSignal.value,
                            openTrashSignal = openTrashSignal.value,
                            remindSignal = remindSignal.value,
                        )
                    }
                }
            }
        }
    }

    // 이미 실행 중일 때 알림 탭으로 재진입하면 여기로 새 인텐트가 온다.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeSignalFromNoti(intent)
    }

    private fun maybeSignalFromNoti(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_FROM_NOTI, false) == true) {
            fromNotiSignal.value = System.currentTimeMillis()
        }
        val rid = intent?.getLongExtra(EXTRA_REMIND_ID, -1L) ?: -1L
        if (rid > 0) remindSignal.value = rid to System.currentTimeMillis()
        if (intent?.getBooleanExtra(EXTRA_OPEN_TRASH, false) == true) {
            openTrashSignal.value = System.currentTimeMillis()
        }
    }

    companion object {
        const val EXTRA_FROM_NOTI = "from_noti"
        const val EXTRA_OPEN_TRASH = "open_trash"
        const val EXTRA_REMIND_ID = "remind_id"
    }
}

// ---- 권한 ----

private fun requiredPermissions(): Array<String> {
    val list = mutableListOf(Manifest.permission.READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.READ_MEDIA_AUDIO)
        list.add(Manifest.permission.POST_NOTIFICATIONS)   // 통화 후 별점 알림
    } else {
        list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    return list.toTypedArray()
}

/** 앱 동작에 필수인 권한(전화상태 + 오디오). 알림 권한은 필수가 아니라 별도. */
private fun essentialPermissions(): Array<String> {
    val list = mutableListOf(Manifest.permission.READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.READ_MEDIA_AUDIO)
    } else {
        list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    return list.toTypedArray()
}

private fun allGranted(ctx: Context): Boolean =
    essentialPermissions().all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

/** 통화 후 표시 알림이 실제로 뜰 수 있는지(권한 + 앱 알림 스위치). */
private fun notificationsOn(ctx: Context): Boolean {
    val perm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    return perm && NotificationManagerCompat.from(ctx).areNotificationsEnabled()
}

private fun openAppNotificationSettings(ctx: Context) {
    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    try { ctx.startActivity(i) } catch (_: Exception) { openAppDetails(ctx) }
}

private fun openAppDetails(ctx: Context) {
    ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
    )
}

/** 전화 앱의 통화 설정 화면(갤럭시는 여기 안에 '통화 녹음'이 있다). 안 되면 전화 앱만 연다. */
const val TERMS_URL = "https://blackcore76.github.io/CallStar/terms.html"
const val PRIVACY_URL = "https://blackcore76.github.io/CallStar/privacy-policy.html"

private fun openWeb(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

private fun openCallSettings(ctx: Context) {
    try {
        ctx.startActivity(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS))
    } catch (_: Exception) {
        try { ctx.startActivity(Intent(Intent.ACTION_DIAL)) } catch (_: Exception) {}
    }
}

private val AUDIO_COLLECTION: Uri
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

@Composable
private fun CallStarApp(
    modifier: Modifier = Modifier,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    fromNotiSignal: Long = 0L,
    openTrashSignal: Long = 0L,
    remindSignal: Pair<Long, Long> = 0L to 0L,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var granted by remember { mutableStateOf(allGranted(ctx)) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var notiOn by remember { mutableStateOf(notificationsOn(ctx)) }
    var newVersion by remember { mutableStateOf(0) }       // Play에 올라온 새 버전 코드(없으면 0)
    var permAsked by remember { mutableStateOf(false) }   // 한 번 거절되면 '설정에서 켜기' 안내

    var rows by remember { mutableStateOf<List<CallRow>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var laterOnly by remember { mutableStateOf(false) }
    var reminders by remember { mutableStateOf(ImportantReminder.dueMap(ctx)) }   // 통화별 다시 알림 시각
    var keepFirst by remember { mutableStateOf(AppPrefs.sortImportantFirst(ctx)) }   // 정렬: ★중요 먼저
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var status by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<List<Long>>(emptyList()) }
    var actionRow by remember { mutableStateOf<CallRow?>(null) }

    // 미리듣기 플레이어 (분류 팝업에서 사용)
    val player = remember { AudioPlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }

    var showSettings by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    // 알림 타고 들어왔을 때 "이 통화들이에요" 강조할 id 집합 + 세션 1회 판단 플래그
    var hlConsumedSignal by remember { mutableStateOf(0L) }
    var blinking by remember { mutableStateOf(false) }   // 알림 진입 시 "여기요~" 깜빡임 진행 중
    val hlPulse = remember { Animatable(1f) }            // 깜빡임 강도(0~1)
    var hlEnabled by remember { mutableStateOf(AppPrefs.highlightEnabled(ctx)) }
    var autoMarkEnabled by remember { mutableStateOf(AppPrefs.autoMarkEnabled(ctx)) }
    var autoKeywords by remember { mutableStateOf(AppPrefs.autoMarkKeywords(ctx)) }
    var isPremium by remember { mutableStateOf(AppPrefs.isPremium(ctx)) }
    var overlayMode by remember { mutableStateOf(AppPrefs.postCallOverlay(ctx)) }
    var backupFolder by remember {
        mutableStateOf(backupFolderName(ctx))
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                AppPrefs.setBackupTreeUri(ctx, uri.toString())
                backupFolder = backupFolderName(ctx)
            } catch (_: Exception) {
            }
        }
    }

    // 시스템 연락처 선택기: READ_CONTACTS 권한 없이, 사용자가 고른 한 명의 이름만 받아온다.
    val contactLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact()
    ) { uri ->
        val name = uri?.let { contactDisplayName(ctx, it) }?.trim()
        if (!name.isNullOrEmpty()) {
            autoKeywords = AppPrefs.addAutoMarkKeyword(ctx, name)
        }
    }

    fun refresh() {
        if (!allGranted(ctx)) return
        loading = true
        scope.launch {
            rows = CallListRepository.load(ctx)
            reminders = ImportantReminder.dueMap(ctx)
            selected = selected intersect rows.map { it.recording.id }.toSet()
            // 앱에서 마킹/삭제한 건을 알림 대기열에도 반영(카운트/표시 동기화)
            NotificationHelper.reconcile(ctx, rows.filter { it.rating == null }.map { it.recording.id }.toSet())
            loading = false
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        granted = allGranted(ctx)
        notiOn = notificationsOn(ctx)
        permAsked = true
        if (granted) refresh()
    }

    // 삭제 요청(시스템 확인 다이얼로그) 결과
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val deleted = pendingDelete
        scope.launch {
            // 실제로 옮겨졌을 때만 표시 정리(취소했는데 ★/△가 사라지던 문제 수정)
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                CallListRepository.forgetRatings(ctx, deleted)
                TrashNotice.rescheduleAsync(ctx)
            }
            selected = selected - deleted.toSet()
            pendingDelete = emptyList()
            rows = CallListRepository.load(ctx)
            NotificationHelper.reconcile(ctx, rows.filter { it.rating == null }.map { it.recording.id }.toSet())
            status = if (result.resultCode == android.app.Activity.RESULT_OK)
                "휴지통으로 옮겼어요 · 30일 안에 설정 > 정리된 통화에서 되살릴 수 있어요"
            else "취소했어요 (파일은 그대로예요)"
        }
    }

    // 🗑 삭제 = 휴지통(30일 보관). 미디어 관리 권한이 있으면 시스템이 묻지 않으므로 우리가 먼저 묻는다.
    var confirmTrash by remember { mutableStateOf<List<Long>?>(null) }

    // ✏ 메모: 원본 파일 이름은 그대로 두고 통화서랍 안에만 제목을 단다
    var memoRow by remember { mutableStateOf<CallRow?>(null) }

    fun doTrash(ids: List<Long>) {
        if (ids.isEmpty()) return
        pendingDelete = ids
        val uris = ids.map { ContentUris.withAppendedId(AUDIO_COLLECTION, it) }
        val pi = MediaStore.createTrashRequest(ctx.contentResolver, uris, true)
        deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
    }

    fun requestDelete(ids: List<Long>) {
        if (ids.isEmpty()) return
        if (AutoClean.canManageMedia(ctx)) confirmTrash = ids else doTrash(ids)
    }

    // 선택한 여러 통화에 별점 일괄 적용 (중요면 플러스 백업도 각각 시도)
    fun applyRatingToSelected(rating: Int) {
        val recs = rows.filter { it.recording.id in selected }.map { it.recording }
        if (recs.isEmpty()) return
        scope.launch {
            recs.forEach { RatingStore.saveNow(ctx, it, rating) }
            val n = recs.size
            selected = emptySet()
            rows = CallListRepository.load(ctx)
            NotificationHelper.reconcile(ctx, rows.filter { it.rating == null }.map { it.recording.id }.toSet())
            status = "$n 건을 " + if (rating == Rating.KEEP) "★ 중요로 표시" else "△ 정리후보로 표시"
        }
    }

    // 화면 복귀 시 권한/목록 갱신
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                granted = allGranted(ctx)
                canOverlay = Settings.canDrawOverlays(ctx)
                notiOn = notificationsOn(ctx)
                AppUpdate.check(ctx) { newVersion = it }
                if (granted) refresh()
            } else if (e == Lifecycle.Event.ON_PAUSE) {
                player.stop()
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(granted) { if (granted) refresh() }

    // 설정 화면이 열려 있을 때 뒤로가기 → 앱 종료 대신 설정만 닫기
    BackHandler(enabled = showSettings) { showSettings = false }

    if (!granted) {
        PermissionGate(
            Modifier.then(modifier),
            denied = permAsked,
            onRequest = { permLauncher.launch(requiredPermissions()) },
            onOpenSettings = { openAppDetails(ctx) },
        )
        return
    }

    // 자동 정리 결과 알림 탭 → "정리된 통화" 화면
    LaunchedEffect(openTrashSignal) { if (openTrashSignal > 0L) { showSettings = false; showTrash = true } }
    // 알림(방금 통화·다시 알림)을 눌러 들어오면 백업함·휴지통·설정 화면은 닫고 목록으로
    LaunchedEffect(fromNotiSignal, remindSignal) {
        if (fromNotiSignal > 0L || remindSignal.first > 0L) {
            showSettings = false; showBackup = false; showTrash = false
        }
    }
    // 앱을 열 때마다 자동 정리 예약을 다시 맞춘다(업데이트·설정 변경 대비)
    LaunchedEffect(Unit) { AutoClean.reschedule(ctx); TrashNotice.rescheduleAsync(ctx, checkNow = true); scope.launch(kotlinx.coroutines.Dispatchers.IO) { ImportantReminder.catchUp(ctx) } }

    if (showTrash) {
        TrashBrowser(modifier = modifier, onBack = { showTrash = false; refresh() })
        return
    }

    // 백업함 전용 화면 (설정과 분리된 전체화면 뷰어)
    if (showBackup) {
        BackupBrowser(
            modifier = modifier,
            onBack = { showBackup = false; refresh() },   // 원본 삭제 반영 위해 복귀 시 목록 갱신
        )
        return
    }

    // ★중요 먼저 / △정리후보만 은 둘 중 하나만 켜진다(동시에 켜면 △만 남아 ★먼저가 의미 없음).
    // ★중요 먼저: ★(최신순) → 미분류(최신순) → △(최신순). 같은 묶음 안은 원래 최신순 유지(안정 정렬).
    fun arrange(src: List<CallRow>): List<CallRow> = when {
        laterOnly -> src.filter { it.rating == Rating.LATER }
        keepFirst -> src.sortedBy { when (it.rating) { Rating.KEEP -> 0; null -> 1; else -> 2 } }
        else -> src
    }
    val visible = arrange(rows)
    val listState = rememberLazyListState()
    // 정렬/필터를 바꾸면 맨 위로(중간 보다 누르면 바뀐 게 안 보여서)
    var firstSort by remember { mutableStateOf(true) }
    LaunchedEffect(keepFirst, laterOnly) {
        if (firstSort) firstSort = false else listState.scrollToItem(0)
    }
    // 알림 타고 들어오면 ON_RESUME 새로고침이 끝난 목록을 기다린다(최대 5초).
    suspend fun awaitFreshRows() {
        kotlinx.coroutines.delay(300)
        kotlinx.coroutines.withTimeoutOrNull(5000) {
            androidx.compose.runtime.snapshotFlow { !loading && rows.isNotEmpty() }.first { it }
        }
    }
    // 다시 알림 타고 들어오면: 필터 풀고 그 통화로 이동 + 배지에 노란 테두리
    var remindFocus by remember { mutableStateOf<Long?>(null) }
    var remindConsumed by remember { mutableStateOf(0L) }
    LaunchedEffect(remindSignal) {
        val (rid, at) = remindSignal
        if (rid > 0 && at > remindConsumed) {
            remindConsumed = at
            awaitFreshRows()
            showSettings = false
            laterOnly = false
            remindFocus = rid
            kotlinx.coroutines.delay(80)
            val idx = arrange(rows).indexOfFirst { it.recording.id == rid }   // 필터 푼 뒤 목록 기준
            if (idx >= 0) listState.animateScrollToItem(idx) else listState.scrollToItem(0)
        }
    }

    // 알림에서 눌러 진입할 때(설정 켜짐 시) "오늘 미분류" 통화로 스크롤 + 2번 반짝(총 2초).
    // 반짝임 후에는 정적 테두리가 그대로 유지된다(오늘 미분류 조건은 목록 렌더에서 판단).
    // fromNotiSignal 은 알림 탭 순간에만 갱신되므로 일반 실행/새로고침엔 반짝이지 않는다.
    LaunchedEffect(fromNotiSignal) {
        if (fromNotiSignal > hlConsumedSignal) {
            hlConsumedSignal = fromNotiSignal
            awaitFreshRows()   // 뒤에 떠 있던 앱이면 옛 목록엔 방금 통화가 없으니, 새로 읽은 뒤에 위치 잡기
            // 방금 통화가 보이게: 정리후보만 보기는 풀고(미분류 통화가 숨으니까) 맨 위 또는 그 통화로
            laterOnly = false
            remindFocus = null
            kotlinx.coroutines.delay(80)
            val list = arrange(rows)
            val firstIdx = list.indexOfFirst {
                it.rating == null && DateUtils.isToday(it.recording.dateModifiedSec * 1000L)
            }
            if (firstIdx >= 0) listState.scrollToItem(firstIdx) else listState.scrollToItem(0)
            if (!AppPrefs.highlightEnabled(ctx)) return@LaunchedEffect
            if (firstIdx >= 0) {
                blinking = true
                hlPulse.snapTo(1f)
                repeat(2) {                       // 번쩍…번쩍 (2회, 약 2초)
                    hlPulse.animateTo(0f, tween(400))
                    hlPulse.animateTo(1f, tween(600))
                }
                blinking = false                  // 이후 정적 테두리로 정착
            }
        }
    }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand),
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("통화서랍", style = typography.headlineSmall)
                    Spacer(Modifier.weight(1f))
                    // 버전 표시: 디버그는 빌드번호 포함, 릴리즈는 버전만
                    Text(
                        if (BuildConfig.DEBUG) {
                            "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                        } else {
                            "v${BuildConfig.VERSION_NAME}"
                        },
                        style = typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "통화녹음 ${rows.size}건 · 평가됨 ${rows.count { it.rating != null }}건",
                    style = typography.bodySmall,
                )
            }
            IconButton(onClick = { refresh() }, enabled = !loading) {
                Text(if (loading) "…" else "↻", style = typography.titleLarge)
            }
            IconButton(onClick = { showSettings = !showSettings }) {
                Text("⚙", style = typography.titleLarge)
            }
        }

        // Play에 새 버전이 있으면 맨 위에 안내 → 누르면 Play 스토어 페이지
        if (newVersion > 0) {
            Spacer(Modifier.height(8.dp))
            NoticeCard(
                title = "새 버전이 있어요",
                body = "Play 스토어에서 업데이트해 주세요.",
                action = "업데이트",
                onAction = { AppUpdate.openStore(ctx) },
            )
        }

        if (showSettings) {
            SettingsPanel(
                isPremium = isPremium,
                backupFolder = backupFolder,
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                overlayMode = overlayMode,
                canOverlay = canOverlay,
                onToggleOverlayMode = {
                    overlayMode = !overlayMode
                    AppPrefs.setPostCallOverlay(ctx, overlayMode)
                },
                onGrantOverlay = {
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${ctx.packageName}"),
                        )
                    )
                },
                onPickFolder = { folderLauncher.launch(null) },
                onTogglePremium = {
                    isPremium = !isPremium
                    AppPrefs.setPremium(ctx, isPremium)
                },
                highlightEnabled = hlEnabled,
                onToggleHighlight = {
                    hlEnabled = !hlEnabled
                    AppPrefs.setHighlightEnabled(ctx, hlEnabled)
                    // 다시 켜면 앞으로 몇 번 더 강조해주도록 카운터 리셋
                    if (hlEnabled) AppPrefs.resetHighlightShownCount(ctx)
                },
                autoMarkEnabled = autoMarkEnabled,
                autoKeywords = autoKeywords,
                onToggleAutoMark = {
                    autoMarkEnabled = !autoMarkEnabled
                    AppPrefs.setAutoMarkEnabled(ctx, autoMarkEnabled)
                },
                onAddKeyword = { autoKeywords = AppPrefs.addAutoMarkKeyword(ctx, it) },
                onRemoveKeyword = { autoKeywords = AppPrefs.removeAutoMarkKeyword(ctx, it) },
                onPickContact = { contactLauncher.launch(null) },
                onOpenBackup = { showSettings = false; showBackup = true },
                onOpenTrash = { showSettings = false; showTrash = true },
                modifier = Modifier.weight(1f),
            )
        } else {

        Spacer(Modifier.height(10.dp))
        // 컨트롤 바: 필터 토글 + 전체선택
        val visibleIds = visible.map { it.recording.id }.toSet()
        val allSelected = visibleIds.isNotEmpty() && selected.containsAll(visibleIds)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PickChip("★중요 먼저", selected = keepFirst, modifier = Modifier.weight(1f)) {
                keepFirst = !keepFirst
                if (keepFirst) laterOnly = false
                AppPrefs.setSortImportantFirst(ctx, keepFirst)
            }
            PickChip("△정리후보만", selected = laterOnly, modifier = Modifier.weight(1f)) {
                laterOnly = !laterOnly
                if (laterOnly && keepFirst) { keepFirst = false; AppPrefs.setSortImportantFirst(ctx, false) }
            }
            PickChip(
                if (allSelected) "전체해제" else "전체선택",
                selected = allSelected,
                modifier = Modifier.weight(1f),
            ) {
                if (visibleIds.isNotEmpty()) selected = if (allSelected) selected - visibleIds else selected + visibleIds
            }
        }
        Spacer(Modifier.height(8.dp))

        // 알림이 꺼져 있으면 통화 후 표시 알림이 안 온다 → 눈에 띄게 알려준다
        if (!overlayMode && !notiOn) {
            NoticeCard(
                title = "알림이 꺼져 있어요",
                body = "통화가 끝나도 중요도 표시 알림이 오지 않아요.",
                action = "알림 켜기",
                onAction = { openAppNotificationSettings(ctx) },
            )
            Spacer(Modifier.height(8.dp))
        }

        // 안내/상태 (일괄 액션은 화면 하단 바로 이동)
        Text(
            if (status.isNotEmpty()) status
            else "누르면 재생·분류 · 체크하면 한꺼번에 처리",
            style = typography.bodySmall,
            color = Color(0xFF9E9E9E),
        )
        Spacer(Modifier.height(8.dp))

        // 목록: 남은 공간 채움
        if (visible.isEmpty()) {
            Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (laterOnly || loading) {
                    Text(
                        if (loading) "불러오는 중…" else "정리후보로 표시된 통화녹음이 없어요",
                        style = typography.bodyMedium,
                        color = Color(0xFF9E9E9E),
                    )
                } else {
                    RecordingSetupGuide(onOpenCallSettings = { openCallSettings(ctx) })
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.recording.id }) { row ->
                    val isChecked = row.recording.id in selected
                    val todayUnmarked = row.rating == null &&
                        DateUtils.isToday(row.recording.dateModifiedSec * 1000L)
                    CallRowItem(
                        row = row,
                        checked = isChecked,
                        todayUnmarked = todayUnmarked,
                        blinking = blinking,
                        blinkAlpha = hlPulse.value,
                        onToggleSelect = {
                            selected = if (isChecked) selected - row.recording.id
                            else selected + row.recording.id
                        },
                        onOpen = {
                            if (remindFocus == row.recording.id) remindFocus = null   // 열어 보면 노란 테두리 해제
                            actionRow = row
                        },
                        remindAt = reminders[row.recording.id],
                        remindFocus = remindFocus == row.recording.id,
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }

        // 하단 고정 일괄 액션 바 (체크 선택 시에만)
        if (selected.isNotEmpty()) {
            SelectionBar(
                count = selected.size,
                totalBytes = rows.filter { it.recording.id in selected }.sumOf { it.recording.sizeBytes },
                onClear = { selected = emptySet() },
                onKeep = { applyRatingToSelected(Rating.KEEP) },
                onLater = { applyRatingToSelected(Rating.LATER) },
                onDelete = { requestDelete(selected.toList()) },
            )
        }
        } // else (설정 열려있지 않을 때만 목록/일괄바 표시)
    }

    confirmTrash?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmTrash = null },
            title = { Text("휴지통으로 옮길까요?") },
            text = {
                Text(
                    "통화녹음 ${ids.size}건을 휴지통으로 옮겨요.\n" +
                        "30일 동안은 설정 > 정리된 통화에서 되살릴 수 있고, " +
                        "그 뒤에는 안드로이드 시스템이 완전히 삭제해요.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmTrash = null; doTrash(ids) }) {
                    Text("휴지통으로", color = DeleteRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmTrash = null }) { Text("취소") } },
        )
    }

    // 항목 탭 → 중요/정리후보/평가해제/삭제 지정
    actionRow?.let { row ->
        ItemActionDialog(
            row = row,
            player = player,
            onKeep = {
                scope.launch { RatingStore.saveNow(ctx, row.recording, Rating.KEEP); refresh() }
                actionRow = null
            },
            onLater = {
                scope.launch { RatingStore.saveNow(ctx, row.recording, Rating.LATER); refresh() }
                actionRow = null
            },
            onClearRating = {
                scope.launch { CallListRepository.forgetRatings(ctx, listOf(row.recording.id)); refresh() }
                actionRow = null
            },
            onMemo = {
                actionRow = null
                memoRow = row
            },
            remindAt = reminders[row.recording.id],
            onRemind = { min ->
                ImportantReminder.set(ctx, row.recording.id, min)
                reminders = ImportantReminder.dueMap(ctx)
            },
            onDelete = {
                val id = row.recording.id
                actionRow = null
                requestDelete(listOf(id))
            },
            onDismiss = { actionRow = null },
        )
    }

    memoRow?.let { row ->
        MemoDialog(
            row = row,
            onDismiss = { memoRow = null },
            onSave = { text ->
                memoRow = null
                scope.launch {
                    MemoStore.set(ctx, row.recording, text)
                    status = if (text.isBlank()) "메모를 지웠어요" else "메모를 저장했어요"
                    refresh()
                }
            },
        )
    }
}

/**
 * 통화 메모 입력창. 원본 파일 이름은 바꾸지 않는다
 * (바꾸면 삼성 전화 앱 통화 기록의 녹음 연결이 영구히 끊김 — 플립4 실기 확인).
 */
@Composable
private fun MemoDialog(
    row: CallRow,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var value by remember(row.recording.id) {
        val t = row.memo ?: ""
        mutableStateOf(TextFieldValue(t, TextRange(t.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (row.memo == null) "메모 달기" else "메모 고치기", style = typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    shortCallName(row.recording.displayName),
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { if (it.text.length <= MemoStore.MAX_LEN) value = it },
                    singleLine = true,
                    placeholder = { Text("예: 인테리어 가견적 통화") },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(
                    "목록에 제목처럼 보여요. 원본 파일 이름은 그대로라 전화 앱 기록에서도 계속 들을 수 있어요. " +
                        "★중요 백업본은 이 메모로 이름이 붙어요.",
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text) }) { Text("저장") }
        },
        dismissButton = {
            Row {
                if (row.memo != null) {
                    TextButton(onClick = { onSave("") }) { Text("메모 지우기", color = DeleteRed) }
                }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}

private fun shortCallName(name: String) = name.removePrefix("통화 녹음 ").removePrefix("통화 ")

/** 화면 하단 고정 일괄 액션 바 (체크 선택 시) */
@Composable
private fun SelectionBar(
    count: Int,
    totalBytes: Long,
    onClear: () -> Unit,
    onKeep: () -> Unit,
    onLater: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${count}건 선택됨 · ${fmtSize(totalBytes)}", style = typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClear) { Text("해제") }
        }
        val pad = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onKeep, modifier = Modifier.weight(1f), contentPadding = pad) {
                Text("★ 중요", maxLines = 1, softWrap = false)
            }
            OutlinedButton(onClick = onLater, modifier = Modifier.weight(1f), contentPadding = pad) {
                Text("△ 정리", maxLines = 1, softWrap = false)
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1.25f), contentPadding = pad) {
                Text("🗑 녹음 삭제", color = DeleteRed, maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 통화별 다시 알림: [N시간 ▾] [M분 ▾] → 고르는 즉시 예약, "8시간 30분 뒤(오후 11:05)" 안내 */
@Composable
private fun RemindPicker(remindAt: Long?, onRemind: (Int) -> Unit) {
    // 남은 시간을 10분 단위로 반올림해 드롭다운 초기값으로
    // 창을 열 때 한 번만: 남은 시간을 10분 단위로 반올림해 초기값
    val left10 = remindAt?.let { ((((it - System.currentTimeMillis()) / 60_000L).toInt() + 5) / 10 * 10).coerceIn(0, 24 * 60) } ?: 0
    var h by remember { mutableStateOf(left10 / 60) }
    var m by remember { mutableStateOf(left10 % 60) }
    var openH by remember { mutableStateOf(false) }
    var openM by remember { mutableStateOf(false) }
    fun apply(nh: Int, nm: Int) {
        h = nh; m = if (nh >= 24) 0 else nm
        onRemind(h * 60 + m)
    }
    Column(Modifier.fillMaxWidth()) {
        Text("⏰ 다시 알림", style = typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { openH = true },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) { Text("${h}시간", Modifier.weight(1f), maxLines = 1); Text("▾") }
                DropdownMenu(openH, { openH = false }, Modifier.heightIn(max = 320.dp)) {
                    ImportantReminder.HOURS.forEach { v ->
                        DropdownMenuItem(text = { Text("${v}시간") }, onClick = { openH = false; apply(v, m) })
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { openM = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = h < 24,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) { Text("${m}분", Modifier.weight(1f), maxLines = 1); Text("▾") }
                DropdownMenu(openM, { openM = false }) {
                    ImportantReminder.MINUTES.forEach { v ->
                        DropdownMenuItem(text = { Text("${v}분") }, onClick = { openM = false; apply(h, v) })
                    }
                }
            }
        }
        val total = h * 60 + m
        val ctx = LocalContext.current
        var exactOk by remember { mutableStateOf(ImportantReminder.canExact(ctx)) }
        // 설정 화면 다녀오면 다시 확인
        val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(life) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    val now = ImportantReminder.canExact(ctx)
                    if (now != exactOk) { exactOk = now; ImportantReminder.reschedule(ctx) }
                }
            }
            life.lifecycle.addObserver(obs)
            onDispose { life.lifecycle.removeObserver(obs) }
        }
        if (remindAt != null && total > 0) {
            val at = java.util.Calendar.getInstance().apply { timeInMillis = remindAt }
            val nextDay = at.get(java.util.Calendar.DAY_OF_YEAR) !=
                java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
            val clock = java.text.SimpleDateFormat("a h:mm", java.util.Locale.KOREA).format(at.time)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${ImportantReminder.spanLabel(total)} 뒤 · ${if (nextDay) "내일 " else ""}$clock",
                    style = typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { h = 0; m = 0; onRemind(0) }) { Text("취소") }
            }
        } else {
            Text(
                "고른 시간 뒤에 한 번 더 알려 드려요",
                style = typography.bodySmall,
                color = Color(0xFF9E9E9E),
            )
        }
        if (!exactOk) {
            // 허용 안 하면 몇 분 늦을 수 있음 → 정각에 받으려면 허용
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "정각에 받으려면 '알람 및 리마인더' 허용",
                    style = typography.bodySmall,
                    color = Color(0xFFE08A00),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    try { ctx.startActivity(ImportantReminder.exactSettingsIntent(ctx)) } catch (_: Exception) {}
                }) { Text("허용") }
            }
        }
    }
}

@Composable
private fun ItemActionDialog(
    row: CallRow,
    player: AudioPlayer,
    onKeep: () -> Unit,
    onLater: () -> Unit,
    onClearRating: () -> Unit,
    onMemo: () -> Unit,
    remindAt: Long?,
    onRemind: (Int) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0) }
    var durMs by remember { mutableStateOf(0) }

    // 다이얼로그 닫히면 재생 정지
    DisposableEffect(Unit) { onDispose { player.stop() } }

    // 재생 중 진행위치 갱신
    LaunchedEffect(playing) {
        while (playing) {
            posMs = player.positionMs()
            durMs = player.durationMs()
            kotlinx.coroutines.delay(250)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                val who = AutoMarkRules.callerLabel(row.recording.displayName).ifBlank { shortCallName(row.recording.displayName) }
                Text(row.memo ?: who, style = typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (row.memo != null) "$who · " else "") +
                        "${formatRowWhen(row.recording.dateModifiedSec)} · ${formatDurKo(row.recording.durationMs)}",
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                )
                // 원래 파일 이름(삼성 녹음 앱·전화 기록에는 이 이름으로 보임)
                Text(
                    "파일: " + row.recording.displayName,
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onKeep,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("★ 중요로 표시" + if (row.rating == Rating.KEEP) " (현재)" else "") }
                OutlinedButton(
                    onClick = onLater,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("△ 정리후보로 표시" + if (row.rating == Rating.LATER) " (현재)" else "") }
                if (row.rating != null) {
                    OutlinedButton(
                        onClick = onClearRating,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("평가 해제") }
                }
                OutlinedButton(
                    onClick = onMemo,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (row.memo == null) "✏ 메모 달기" else "✏ 메모 고치기") }

                RemindPicker(remindAt = remindAt, onRemind = onRemind)

                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("🗑 녹음 삭제", color = DeleteRed) }

                Spacer(Modifier.height(4.dp))
                // 하단 라인: ▶ 재생하기(좌) ↔ 닫기(우)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = {
                        if (playing) {
                            player.stop(); playing = false; posMs = 0
                        } else {
                            player.play(ctx, row.recording.uri) { playing = false; posMs = 0 }
                            playing = true
                        }
                    }) { Text(if (playing) "⏸ 정지" else "▶ 재생하기") }
                    TextButton(onClick = onDismiss) { Text("닫기") }
                }

                // 재생바 + 시간 (재생 중이거나 탐색 위치가 있을 때) — 팝업 하단
                if (playing || posMs > 0) {
                    Slider(
                        value = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { frac ->
                            if (durMs > 0) {
                                val target = (frac * durMs).toInt()
                                player.seekTo(target)
                                posMs = target
                            }
                        },
                    )
                    Text(
                        "${fmtClock(posMs)} / ${fmtClock(durMs)}",
                        style = typography.bodySmall,
                        color = Color(0xFF9E9E9E),
                    )
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun CallRowItem(
    row: CallRow,
    checked: Boolean,
    todayUnmarked: Boolean,   // 오늘 통화인데 아직 미분류 → 테두리로 주목
    blinking: Boolean,        // 알림 진입 직후 "여기요~" 깜빡임 중
    blinkAlpha: Float,        // 깜빡임 강도(0~1)
    onToggleSelect: () -> Unit,
    onOpen: () -> Unit,
    remindAt: Long? = null,
    remindFocus: Boolean = false,   // 다시 알림으로 들어온 통화 → 배지 노란 테두리
) {
    val accent = MaterialTheme.colorScheme.primary
    // 오늘 미분류면 테두리 표시. 알림 진입 직후엔 깜빡이고, 이후엔 그날 내내 정적 유지.
    val borderAlpha = if (todayUnmarked) (if (blinking) blinkAlpha else 1f) else 0f
    val cardModifier = Modifier
        .fillMaxWidth()
        .then(
            if (todayUnmarked) Modifier.border(
                2.dp,
                accent.copy(alpha = borderAlpha.coerceIn(0f, 1f)),
                RoundedCornerShape(12.dp),
            )
            else Modifier
        )
        .clickable { onOpen() }   // 본문 탭 → 재생/중요/정리후보/삭제
    Card(cardModifier) {
        Row(
            Modifier.padding(start = 4.dp, top = 10.dp, bottom = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggleSelect() })  // 체크 → 일괄 처리 선택
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                // 제목: 메모 > 상대(이름·번호). 날짜·시각은 아래 줄에 있으니 파일명 꼬리(_YYMMDD_HHMMSS.m4a)는 뺀다.
                val who = AutoMarkRules.callerLabel(row.recording.displayName).ifBlank { shortCallName(row.recording.displayName) }
                Text(
                    row.memo ?: who,
                    style = typography.bodyMedium,
                    fontWeight = if (row.memo != null) FontWeight.SemiBold else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.memo != null) {
                    Text(
                        who,
                        style = typography.bodySmall,
                        color = Color(0xFF9E9E9E),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "${formatRowWhen(row.recording.dateModifiedSec)} · ${formatDurKo(row.recording.durationMs)}",
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RatingBadge(row.rating, focus = remindFocus)
                if (remindAt != null) {
                    Text(
                        "⏰ " + java.text.SimpleDateFormat("H:mm", java.util.Locale.KOREA).format(java.util.Date(remindAt)),
                        style = typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun RatingBadge(rating: Int?, focus: Boolean = false) {
    val (text, color) = when (rating) {
        null -> "—" to Color(0xFFBDBDBD)
        Rating.KEEP -> "★ 중요" to StarGold
        Rating.LATER -> "△ 정리" to LaterGray
        else -> "$rating" to Color(0xFF9E9E9E)  // 레거시 값 대비
    }
    Box(
        Modifier
            .width(64.dp)
            .height(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = color.copy(alpha = 0.15f),
            shape = RoundedCornerShape(8.dp),
            border = if (focus) BorderStroke(2.dp, StarGold) else null,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text, style = typography.bodySmall, color = color)
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    isPremium: Boolean,
    backupFolder: String?,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    overlayMode: Boolean,
    canOverlay: Boolean,
    onToggleOverlayMode: () -> Unit,
    onGrantOverlay: () -> Unit,
    onPickFolder: () -> Unit,
    onTogglePremium: () -> Unit,
    highlightEnabled: Boolean,
    onToggleHighlight: () -> Unit,
    autoMarkEnabled: Boolean,
    autoKeywords: List<String>,
    onToggleAutoMark: () -> Unit,
    onAddKeyword: (String) -> Unit,
    onRemoveKeyword: (String) -> Unit,
    onPickContact: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    Card(modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ══════════ 기본 기능 ══════════
            Text("통화 후 알림 방식", style = typography.titleMedium)
            ChoiceRow(
                selected = !overlayMode,
                title = "알림으로 남기기 (권장)",
                desc = "잠금화면·알림창에 남아, 나중에 봐도 바로 마킹",
                onClick = { if (overlayMode) onToggleOverlayMode() },
            )
            ChoiceRow(
                selected = overlayMode,
                title = "즉시 팝업",
                desc = "통화 끝나면 화면에 바로 팝업 (오버레이 권한 필요)",
                onClick = { if (!overlayMode) onToggleOverlayMode() },
            )
            if (overlayMode && !canOverlay) {
                OutlinedButton(onClick = onGrantOverlay, modifier = Modifier.fillMaxWidth()) {
                    Text("오버레이 권한 켜기")
                }
            }

            Spacer(Modifier.height(6.dp))
            Text("알림 안내 강조", style = typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (highlightEnabled) "켜짐" else "꺼짐", style = typography.bodyMedium)
                    Text(
                        "오늘 아직 분류 안 한 통화를 테두리로 표시하고, 알림 타고 오면 2번 반짝여요",
                        style = typography.bodySmall,
                        color = Color(0xFF9E9E9E),
                    )
                }
                Switch(checked = highlightEnabled, onCheckedChange = { onToggleHighlight() })
            }


            Spacer(Modifier.height(6.dp))
            Text("화면 테마", style = typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    if (m == themeMode) {
                        Button(onClick = { }, modifier = Modifier.weight(1f)) { Text(m.label) }
                    } else {
                        OutlinedButton(onClick = { onThemeChange(m) }, modifier = Modifier.weight(1f)) {
                            Text(m.label)
                        }
                    }
                }
            }

            // ══════════ 플러스 기능 (별도 박스) ══════════
            Spacer(Modifier.height(12.dp))
            val accent = MaterialTheme.colorScheme.primary
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.06f)),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "⭐ 플러스 기능",
                            style = typography.titleMedium,
                            color = accent,
                            modifier = Modifier.weight(1f),
                        )
                        // 무료 공개 중에는 토글을 숨긴다(결제 붙일 때 PLUS_FREE=false 로 복귀)
                        if (!AppPrefs.PLUS_FREE) {
                            Switch(checked = isPremium, onCheckedChange = { onTogglePremium() })
                        }
                    }
                    Text(
                        when {
                            AppPrefs.PLUS_FREE -> "지금은 모두 무료로 열려 있어요"
                            isPremium -> "켜짐 · 아래 기능이 동작해요"
                            else -> "꺼짐 · 켜면 아래 기능이 동작해요"
                        },
                        style = typography.bodySmall,
                        color = Color(0xFF9E9E9E),
                    )

                    HorizontalDivider(Modifier.padding(vertical = 2.dp))

                    // 자동 백업
                    Text("중요 통화 자동 백업", style = typography.titleSmall)
                    Text(
                        "★중요로 표시하면 원본은 그대로 두고 지정 폴더로 복사돼요.",
                        style = typography.bodySmall,
                        color = Color(0xFF757575),
                    )
                    Text("백업 폴더: " + (backupFolder ?: "미지정"), style = typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onPickFolder,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text("백업 폴더 지정", maxLines = 1, softWrap = false)
                        }
                        Button(
                            onClick = onOpenBackup,
                            enabled = backupFolder != null,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) { Text("백업 통화 보기", maxLines = 1, softWrap = false) }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 2.dp))

                    // 자동 정리
                    AutoCleanSection(onOpenTrash = onOpenTrash)

                    HorizontalDivider(Modifier.padding(vertical = 2.dp))

                    // 자동 중요 번호/이름
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("자동 중요 번호/이름", style = typography.titleSmall)
                            Text(
                                "등록한 이름/번호와의 통화는 묻지 않고 ★중요로 표시(+백업)",
                                style = typography.bodySmall,
                                color = Color(0xFF9E9E9E),
                            )
                        }
                        Switch(checked = autoMarkEnabled, onCheckedChange = { onToggleAutoMark() })
                    }
                    OutlinedButton(onClick = onPickContact, modifier = Modifier.fillMaxWidth()) {
                        Text("📇 연락처에서 선택")
                    }
                    var kwInput by remember { mutableStateOf("") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = kwInput,
                            onValueChange = { kwInput = it },
                            singleLine = true,
                            label = { Text("직접 입력 (이름·번호)") },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onAddKeyword(kwInput); kwInput = "" },
                            enabled = kwInput.isNotBlank(),
                        ) { Text("추가") }
                    }
                    if (autoKeywords.isEmpty()) {
                        Text(
                            "아직 등록된 항목이 없어요. 예: 큰형, 회사, 01012345678",
                            style = typography.bodySmall,
                            color = Color(0xFF9E9E9E),
                        )
                    } else {
                        // 목록은 줄 간격 없이 촘촘하게(항목이 많아도 설정이 길어지지 않게)
                        Column {
                            autoKeywords.forEach { kw ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("• $kw", style = typography.bodyMedium, modifier = Modifier.weight(1f))
                                    Text(
                                        "삭제",
                                        style = typography.labelLarge,
                                        color = accent,
                                        modifier = Modifier
                                            .clickable { onRemoveKeyword(kw) }
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "연락처에서 고르면 그 이름과 ‘정확히 일치’하는 통화만 자동 처리돼요. 저장 안 된 번호는 직접 입력하세요.",
                        style = typography.bodySmall,
                        color = Color(0xFF757575),
                    )
                }
            }

            // 이용 안내 · 개인정보처리방침 (GitHub Pages)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { openWeb(ctx, TERMS_URL) }) { Text("이용 안내") }
                TextButton(onClick = { openWeb(ctx, PRIVACY_URL) }) { Text("개인정보처리방침") }
            }
        }
    }
}

/** 설정의 라디오형 선택 카드 (알림 방식 등 이지선다). 고른 쪽이 강조된다. */
@Composable
private fun ChoiceRow(
    selected: Boolean,
    title: String,
    desc: String,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Card(
        Modifier.fillMaxWidth().clickable { onClick() },
        colors = CardDefaults.cardColors(
            containerColor = if (selected) accent.copy(alpha = 0.12f) else Color.Transparent,
        ),
        border = if (selected) BorderStroke(2.dp, accent)
        else BorderStroke(1.dp, Color(0x33808080)),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = typography.bodyLarge)
                Text(desc, style = typography.bodySmall, color = Color(0xFF9E9E9E))
            }
        }
    }
}

/** 백업 폴더 안의 한 파일. */
private data class BackupFile(
    val doc: DocumentFile,
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
)

/**
 * 백업함 — 플러스 백업 폴더 전용 뷰어(설정과 분리된 전체화면).
 * SAF 영구권한으로 폴더를 읽어 목록 표시 → 재생 청취 → 필요 없으면 백업본만 삭제.
 * (원본 통화녹음과 평가는 건드리지 않는다. 여기 삭제 = 백업 복사본만 제거.)
 */
@Composable
private fun BackupBrowser(modifier: Modifier = Modifier, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val treeStr = remember { AppPrefs.backupTreeUri(ctx) }
    val player = remember { AudioPlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }

    var files by remember { mutableStateOf<List<BackupFile>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var activeUri by remember { mutableStateOf<String?>(null) }   // 펼쳐진(선택된) 행
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0) }
    var durMs by remember { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf<BackupFile?>(null) }   // 원본 없는 경우: 백업본만 삭제 확인
    // 원본까지 지울 때 쓰는 시스템 삭제창 대기 상태 (백업본, 원본 id)
    var pendingFull by remember { mutableStateOf<Pair<BackupFile, Long>?>(null) }
    // 원본이 있을 때 우리 확인창(원본 휴지통 + 백업본 삭제를 분명히 알림)
    var confirmFull by remember { mutableStateOf<Pair<BackupFile, CallRecording>?>(null) }

    fun stopPlay() { player.stop(); playing = false; posMs = 0; durMs = 0 }

    // 시스템 뒤로가기/제스처 → 앱 종료 대신 메인 목록으로 복귀
    BackHandler { stopPlay(); onBack() }

    // 원본(MediaStore) 삭제 시스템 확인창 결과
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val pend = pendingFull
        pendingFull = null
        if (pend != null && result.resultCode == android.app.Activity.RESULT_OK) {
            val (bf, originalId) = pend
            if (activeUri == bf.doc.uri.toString()) stopPlay()
            scope.launch {
                withContext(Dispatchers.IO) {
                    try { bf.doc.delete() } catch (_: Exception) {}   // 백업본 조용히 삭제
                }
                CallListRepository.forgetRatings(ctx, listOf(originalId))   // ★중요 평가도 해제
                TrashNotice.rescheduleAsync(ctx)
                files = files.filterNot { it.doc.uri == bf.doc.uri }
            }
        }
    }

    // 원본은 휴지통(30일), 확정되면 백업본 삭제
    fun doFullDelete(f: BackupFile, original: CallRecording) {
        pendingFull = f to original.id
        val pi = MediaStore.createTrashRequest(ctx.contentResolver, listOf(original.uri), true)
        deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
    }

    // 🗑 삭제 요청: 원본 있으면 우리 확인창 → 원본 휴지통 + 백업본 삭제, 없으면 백업본만 확인 후 삭제
    fun requestFullDelete(f: BackupFile) {
        scope.launch {
            val original = withContext(Dispatchers.IO) {
                CallRecordingFinder.findByDisplayName(ctx, f.name)
                    ?: MemoStore.originalNameForBackup(ctx, f.name)?.let { CallRecordingFinder.findByDisplayName(ctx, it) }
            }
            if (original != null) {
                confirmFull = f to original
            } else {
                confirmDelete = f   // 원본 없음(백업본이 유일본) → 자체 확인창
            }
        }
    }

    LaunchedEffect(reload) {
        loading = true
        files = withContext(Dispatchers.IO) {
            if (treeStr == null) return@withContext emptyList()
            try {
                DocumentFile.fromTreeUri(ctx, Uri.parse(treeStr))
                    ?.listFiles()
                    ?.filter { it.isFile && isAudioBackup(it) }   // 통화녹음(오디오)만 — 폴더에 다른 파일 섞여도 무시
                    ?.map { BackupFile(it, it.name ?: "(이름 없음)", it.length(), it.lastModified()) }
                    ?.sortedByDescending { it.modifiedMs }
                    ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        loading = false
    }

    LaunchedEffect(playing) {
        while (playing) {
            posMs = player.positionMs(); durMs = player.durationMs()
            kotlinx.coroutines.delay(250)
        }
    }

    val filtered = if (query.isBlank()) files
        else files.filter { it.name.contains(query.trim(), ignoreCase = true) }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { stopPlay(); onBack() }) {
                Text("←", style = typography.titleLarge)
            }
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text("백업함", style = typography.headlineSmall)
                Text(
                    "★중요로 백업된 통화 · 눌러서 듣기",
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                )
            }
            IconButton(onClick = { reload++ }, enabled = !loading) {
                Text(if (loading) "…" else "↻", style = typography.titleLarge)
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("이름 검색") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )

        when {
            treeStr == null -> CenterNote("백업 폴더가 지정되지 않았어요.\n설정에서 먼저 지정하세요.")
            loading -> CenterNote("불러오는 중…")
            filtered.isEmpty() -> CenterNote(
                if (files.isEmpty()) "백업된 통화가 없어요." else "검색 결과가 없어요.",
            )
            else -> LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.doc.uri.toString() }) { f ->
                    val uriStr = f.doc.uri.toString()
                    val isActive = activeUri == uriStr
                    Card(
                        Modifier.fillMaxWidth().clickable {
                            stopPlay()
                            activeUri = if (isActive) null else uriStr
                        },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                f.name.removePrefix("통화 녹음 ").removePrefix("통화 "),
                                style = typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${formatYMD(f.modifiedMs / 1000)} · ${fmtSize(f.sizeBytes)}",
                                style = typography.bodySmall,
                                color = Color(0xFF9E9E9E),
                            )
                            if (isActive) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = {
                                        if (playing) {
                                            player.stop(); playing = false; posMs = 0
                                        } else {
                                            player.play(ctx, f.doc.uri) { playing = false; posMs = 0 }
                                            playing = true
                                        }
                                    }) { Text(if (playing) "⏸ 정지" else "▶ 재생하기") }
                                    TextButton(onClick = { requestFullDelete(f) }) {
                                        Text("🗑 삭제", color = DeleteRed)
                                    }
                                }
                                if (playing || posMs > 0) {
                                    Slider(
                                        value = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f,
                                        onValueChange = { frac ->
                                            if (durMs > 0) {
                                                val t = (frac * durMs).toInt()
                                                player.seekTo(t); posMs = t
                                            }
                                        },
                                    )
                                    Text(
                                        "${fmtClock(posMs)} / ${fmtClock(durMs)}",
                                        style = typography.bodySmall,
                                        color = Color(0xFF9E9E9E),
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }

    // 원본도 있는 경우: 무엇이 어떻게 지워지는지 먼저 분명히 알린다
    confirmFull?.let { (f, original) ->
        val shortName = f.name.removePrefix("통화 녹음 ").removePrefix("통화 ")
        AlertDialog(
            onDismissRequest = { confirmFull = null },
            title = { Text("원본과 백업본을 함께 지울까요?") },
            text = {
                Text(
                    "‘$shortName’\n\n" +
                        "· 원본: 휴지통으로 옮겨요. 30일 동안 정리된 통화에서 되살릴 수 있어요.\n" +
                        "· 백업본: 바로 삭제돼요. 되돌릴 수 없어요.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmFull = null; doFullDelete(f, original) }) {
                    Text("둘 다 지우기", color = DeleteRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmFull = null }) { Text("취소") } },
        )
    }

    // 원본이 이미 없는 경우(백업본이 유일본): 자체 확인 후 백업본만 삭제
    confirmDelete?.let { f ->
        val shortName = f.name.removePrefix("통화 녹음 ").removePrefix("통화 ")
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("백업본 삭제") },
            text = {
                Text(
                    "‘$shortName’ 을(를) 삭제할까요?\n" +
                        "원본은 이미 없고 이 백업본이 유일해요. 되돌릴 수 없어요.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = f
                    confirmDelete = null
                    if (activeUri == target.doc.uri.toString()) stopPlay()
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            try { target.doc.delete() } catch (e: Exception) { false }
                        }
                        if (ok) files = files.filterNot { it.doc.uri == target.doc.uri }
                        else reload++   // 실패 시 재조회로 상태 맞춤
                    }
                }) { Text("삭제", color = DeleteRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("취소") }
            },
        )
    }
}

/** 백업함의 빈/로딩/무결과 안내 (가운데 정렬). */
@Composable
private fun ColumnScope.CenterNote(text: String) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = typography.bodyMedium,
            color = Color(0xFF9E9E9E),
            textAlign = TextAlign.Center,
        )
    }
}

/** 백업 폴더에 다른 파일이 섞여 있어도 통화녹음(오디오)만 골라낸다. */
private fun isAudioBackup(doc: DocumentFile): Boolean {
    if (doc.type?.startsWith("audio/") == true) return true
    val n = (doc.name ?: "").lowercase()
    return n.endsWith(".m4a") || n.endsWith(".mp3") || n.endsWith(".amr") ||
        n.endsWith(".aac") || n.endsWith(".wav") || n.endsWith(".3gp") || n.endsWith(".ogg")
}

/** 파일 크기 사람이 읽기 좋게. */
private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0B"
    val kb = bytes / 1024.0
    return if (kb < 1024) "%.0fKB".format(kb) else "%.1fMB".format(kb / 1024.0)
}

/** 연락처 선택기에서 받은 URI로 표시 이름만 조회(READ_CONTACTS 불필요 — 선택 항목에 임시 접근 허용). */
private fun contactDisplayName(context: Context, uri: android.net.Uri): String? {
    return try {
        context.contentResolver.query(
            uri,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }
}

/** 백업 폴더의 표시 이름 (트리 URI → 폴더명) */
private fun backupFolderName(context: Context): String? {
    val s = AppPrefs.backupTreeUri(context) ?: return null
    return try {
        DocumentFile.fromTreeUri(context, Uri.parse(s))?.name ?: s
    } catch (_: Exception) {
        s
    }
}

@Composable
private fun PermissionGate(
    modifier: Modifier = Modifier,
    denied: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.ic_brand),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text("통화서랍", style = typography.headlineSmall)
        }
        Text(
            "통화가 끝나면 바로 중요도를 표시하고, 쌓인 통화녹음을 정리해요.",
            style = typography.bodyMedium,
        )
        SetupStep("1", "권한 허용", "전화 상태 · 오디오 읽기 · 알림 권한을 허용해 주세요.")
        SetupStep("2", "갤럭시 통화 자동 녹음 켜기", "전화 앱 → ⋮ → 설정 → 통화 녹음 → 통화 자동 녹음")
        SetupStep("3", "통화 후 알림에서 표시", "★중요 · △정리후보 · 🗑녹음 삭제 중 하나만 누르면 끝이에요.")
        Text(
            "통화서랍은 통화를 녹음하지 않고, 녹음 파일을 어디에도 보내지 않아요.",
            style = typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (denied) {
            Text(
                "권한이 허용되지 않았어요. 요청 창이 뜨지 않으면 설정에서 직접 켜 주세요.",
                style = typography.bodySmall,
                color = DeleteRed,
            )
        }
        Button(onClick = onRequest, modifier = Modifier.fillMaxWidth()) {
            Text(if (denied) "다시 권한 요청" else "권한 허용하고 시작하기")
        }
        if (denied) {
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text("설정에서 직접 켜기")
            }
        }
    }
}

@Composable
private fun SetupStep(num: String, title: String, desc: String) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(num, style = typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = typography.titleSmall)
            Text(desc, style = typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 통화녹음이 하나도 없을 때: 대개 갤럭시 자동 녹음이 꺼져 있는 경우라 켜는 길을 안내. */
@Composable
private fun RecordingSetupGuide(onOpenCallSettings: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("아직 통화녹음이 없어요", style = typography.titleMedium)
        Text(
            "갤럭시 통화 자동 녹음을 켜 두면\n다음 통화부터 여기에 나타나요.",
            style = typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "전화 앱 → ⋮ → 설정 → 통화 녹음 → 통화 자동 녹음",
            style = typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onOpenCallSettings) { Text("전화 설정 열기") }
    }
}

@Composable
private fun NoticeCard(title: String, body: String, action: String, onAction: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(body, style = typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

// ---- 포맷 ----

/** 목록용 짧은 날짜: 올해면 "12월 5일 (토) 22:13", 아니면 "25.12.05 (금) 22:13" */
private fun formatRowWhen(sec: Long): String {
    if (sec <= 0) return "-"
    val d = Date(sec * 1000L)
    val sameYear = SimpleDateFormat("yyyy", Locale.KOREA).let { it.format(d) == it.format(Date()) }
    return SimpleDateFormat(if (sameYear) "M월 d일 (E) HH:mm" else "yy.MM.dd (E) HH:mm", Locale.KOREA).format(d)
}

private fun formatYMD(sec: Long): String =
    if (sec <= 0) "-"
    else SimpleDateFormat("yyyy년 MM월 dd일", Locale.KOREA).format(Date(sec * 1000L))

private fun formatHM(sec: Long): String =
    if (sec <= 0) "-"
    else SimpleDateFormat("HH시 mm분", Locale.KOREA).format(Date(sec * 1000L))

private fun formatDurKo(ms: Long): String {
    val total = ms / 1000
    val m = total / 60
    val s = total % 60
    return if (m > 0) "${m}분 ${s}초" else "${s}초"
}

/** 재생바 시간 표기 m:ss */
private fun fmtClock(ms: Int): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}

// ══════════ [플러스] 자동 정리 ══════════

private val DOW_LABELS = listOf(
    java.util.Calendar.SUNDAY to "일", java.util.Calendar.MONDAY to "월", java.util.Calendar.TUESDAY to "화",
    java.util.Calendar.WEDNESDAY to "수", java.util.Calendar.THURSDAY to "목", java.util.Calendar.FRIDAY to "금",
    java.util.Calendar.SATURDAY to "토",
)

/** 작은 선택 칩(요일·시간·주기). */
@Composable
private fun PickChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        color = if (selected) accent else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) accent else Color(0x55808080)),
    ) {
        Box(Modifier.padding(vertical = 8.dp, horizontal = 2.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                maxLines = 1,
                softWrap = false,
                style = typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 설정 > 플러스 박스 안의 자동 정리 구역. 설정값은 AppPrefs에 바로 저장하고 예약을 다시 잡는다. */
@Composable
private fun AutoCleanSection(onOpenTrash: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(AppPrefs.autoCleanEnabled(ctx)) }
    var askEnable by remember { mutableStateOf(false) }
    var dow by remember { mutableStateOf(AppPrefs.autoCleanDow(ctx)) }
    var hour by remember { mutableStateOf(AppPrefs.autoCleanHour(ctx)) }
    var weeks by remember { mutableStateOf(AppPrefs.autoCleanWeeks(ctx)) }
    var canManage by remember { mutableStateOf(AutoClean.canManageMedia(ctx)) }
    var pendingCount by remember { mutableStateOf(0) }
    var pendingBytes by remember { mutableStateOf(0L) }
    var tick by remember { mutableStateOf(0) }
    var confirmNow by remember { mutableStateOf(false) }

    // 설정 화면으로 돌아올 때(권한 화면 다녀온 뒤 등) 권한 상태와 대상 수 갱신
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) { canManage = AutoClean.canManageMedia(ctx); tick++ }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(tick) {
        val t = withContext(Dispatchers.IO) { AutoClean.targets(ctx) }
        pendingCount = t.size; pendingBytes = t.sumOf { it.size }
    }

    fun save() {
        AppPrefs.setAutoCleanEnabled(ctx, enabled); AppPrefs.setAutoCleanDow(ctx, dow)
        AppPrefs.setAutoCleanHour(ctx, hour); AppPrefs.setAutoCleanWeeks(ctx, weeks)
        AutoClean.reschedule(ctx)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("정리후보 자동 정리", style = typography.titleSmall)
            Text(
                "정한 요일 새벽에 표시한 지 하루 지난 △정리후보를 휴지통으로 옮겨요 (30일 뒤 시스템이 완전 삭제)",
                style = typography.bodySmall,
                color = Color(0xFF9E9E9E),
            )
        }
        Switch(checked = enabled, onCheckedChange = {
            // 켤 때는 무엇이 언제 어떻게 지워지는지 먼저 확인받는다. 끌 때는 바로.
            if (it) askEnable = true else { enabled = false; save() }
        })
    }

    if (askEnable) {
        AlertDialog(
            onDismissRequest = { askEnable = false },
            title = { Text("자동 정리를 켤까요?") },
            text = {
                Text(
                    "· 정한 요일 새벽에, △정리후보로 표시한 지 24시간이 지난 통화녹음을 휴지통으로 옮겨요.\n" +
                        "· 휴지통에서는 30일 동안 설정 > 정리된 통화에서 되살릴 수 있어요.\n" +
                        "· 30일이 지나면 안드로이드 시스템이 완전히 삭제해요. 그 뒤에는 통화서랍을 포함해 누구도 되살릴 수 없어요.\n" +
                        "· 통화서랍을 지우면 휴지통의 통화를 되살릴 수 없어요.\n" +
                        "· 완전 삭제 3일 전에 알림으로 한 번 더 알려 드려요.\n\n" +
                        "남겨야 할 통화는 ★중요로 표시하거나 따로 백업해 주세요. (설정 맨 아래 이용 안내)",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askEnable = false
                    AppPrefs.setAutoCleanAgreedAt(ctx, System.currentTimeMillis())
                    enabled = true; save()
                }) { Text("이해했고 켤게요") }
            },
            dismissButton = { TextButton(onClick = { askEnable = false }) { Text("취소") } },
        )
    }

    if (enabled) {
        Text("주기", style = typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1 to "매주", 2 to "2주마다", 4 to "4주마다").forEach { (w, l) ->
                PickChip(l, weeks == w, Modifier.weight(1f)) { weeks = w; save() }
            }
        }
        Text("요일", style = typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DOW_LABELS.forEach { (d, l) -> PickChip(l, dow == d, Modifier.weight(1f)) { dow = d; save() } }
        }
        Text("새벽 시간", style = typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..5).forEach { h -> PickChip("${h}시", hour == h, Modifier.weight(1f)) { hour = h; save() } }
        }
        val next = AutoClean.nextRunAt(ctx)
        if (next != null) {
            Text(
                "다음 정리: " + SimpleDateFormat("M월 d일(E) a h시 무렵", Locale.KOREA).format(Date(next)),
                style = typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // 미디어 관리 권한 안내(안드12+). 없으면 정리 시점에 알림을 한 번 눌러야 함.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !canManage) {
            Text(
                "미디어 관리 권한을 켜면 새벽에 확인 없이 자동으로 정리돼요. 켜지 않으면 정리할 때 알림을 한 번 눌러 주셔야 해요.",
                style = typography.bodySmall,
                color = Color(0xFF757575),
            )
            OutlinedButton(
                onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("미디어 관리 권한 켜기") }
        }
    }

    Text(
        if (pendingCount > 0) "지금 정리후보 ${pendingCount}건 · ${AutoClean.fmtBytes(pendingBytes)}" else "지금 정리후보가 없어요",
        style = typography.bodySmall,
        color = Color(0xFF757575),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { confirmNow = true },
            enabled = pendingCount > 0,
            modifier = Modifier.weight(1f),
        ) { Text(if (pendingCount > 0) "지금 정리" else "정리할 통화 없음") }
        OutlinedButton(onClick = onOpenTrash, modifier = Modifier.weight(1f)) { Text("정리된 통화") }
    }

    if (confirmNow) {
        AlertDialog(
            onDismissRequest = { confirmNow = false },
            title = { Text("지금 정리할까요?") },
            text = {
                Text(
                    "△정리후보 ${pendingCount}건(${AutoClean.fmtBytes(pendingBytes)})을 휴지통으로 옮겨요.\n" +
                        "30일 동안은 \"정리된 통화\"에서 되살릴 수 있고, 그 뒤에는 안드로이드 시스템이 완전히 삭제해요.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmNow = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            val list = AutoClean.targets(ctx)
                            if (AutoClean.canManageMedia(ctx)) AutoClean.trashSilently(ctx, list)
                            else ctx.startActivity(DeleteRequestActivity.trashIntent(ctx, list.map { it.id }.toLongArray()))
                        }
                        tick++
                    }
                }) { Text("정리") }
            },
            dismissButton = { TextButton(onClick = { confirmNow = false }) { Text("취소") } },
        )
    }
}

/** 휴지통에 있는 통화녹음 한 건. */
private data class TrashedCall(val id: Long, val name: String, val size: Long, val expiresSec: Long)

/** 휴지통(30일 보관)에 있는 통화녹음 조회 — 통화 폴더만. */
private fun queryTrashedCalls(context: Context): List<TrashedCall> {
    val args = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_EXPIRES} DESC")
    }
    val out = ArrayList<TrashedCall>()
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
                out += TrashedCall(c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getLong(3))
            }
        }
    } catch (_: Exception) {}
    return out
}

/** "정리된 통화" — 휴지통에 있는 통화녹음을 보고 되살리는 화면. */
@Composable
private fun TrashBrowser(modifier: Modifier = Modifier, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<TrashedCall>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var status by remember { mutableStateOf("") }

    BackHandler { onBack() }

    LaunchedEffect(reload) {
        loading = true
        items = withContext(Dispatchers.IO) { queryTrashedCalls(ctx) }
        selected = selected intersect items.map { it.id }.toSet()
        loading = false
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { r ->
        status = if (r.resultCode == android.app.Activity.RESULT_OK) "되살렸어요. 원래 목록에서 다시 보여요." else "되살리기를 취소했어요."
        selected = emptySet(); reload++
    }

    fun restore(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val uris = ids.map { ContentUris.withAppendedId(AutoClean.COLLECTION, it) }
        val pi = MediaStore.createTrashRequest(ctx.contentResolver, uris, false)
        restoreLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
    }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Text("←", style = typography.titleLarge) }
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text("정리된 통화", style = typography.headlineSmall)
                Text(
                    "휴지통에 30일 보관 후 시스템이 완전 삭제해요 · 골라서 되살릴 수 있어요\n앱을 지우면 되살릴 수 없으니, 필요한 통화는 미리 되살려 주세요",
                    style = typography.bodySmall,
                    color = Color(0xFF9E9E9E),
                )
            }
            IconButton(onClick = { reload++ }, enabled = !loading) {
                Text(if (loading) "…" else "↻", style = typography.titleLarge)
            }
        }
        if (status.isNotEmpty()) {
            Text(status, style = typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(6.dp))

        when {
            loading -> CenterNote("불러오는 중…")
            items.isEmpty() -> CenterNote("휴지통에 있는 통화녹음이 없어요.")
            else -> LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items, key = { it.id }) { t ->
                    val checked = t.id in selected
                    Card(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (checked) selected - t.id else selected + t.id
                        },
                    ) {
                        Row(
                            Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = {
                                selected = if (checked) selected - t.id else selected + t.id
                            })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.name.removePrefix("통화 녹음 ").removePrefix("통화 "),
                                    style = typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val left = ((t.expiresSec * 1000L - System.currentTimeMillis() + 86_399_999L) / 86_400_000L).coerceAtLeast(0)   // 올림: 방금 옮긴 건 "30일 뒤"
                                Text(
                                    "${fmtSize(t.size)} · ${left}일 뒤 완전 삭제",
                                    style = typography.bodySmall,
                                    color = Color(0xFF9E9E9E),
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }

        if (items.isNotEmpty()) {
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { selected = if (selected.size == items.size) emptySet() else items.map { it.id }.toSet() },
                    modifier = Modifier.weight(1f),
                ) { Text(if (selected.size == items.size) "전체해제" else "전체선택") }
                Button(
                    onClick = { scope.launch { restore(selected) } },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("되살리기 (${selected.size})") }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
