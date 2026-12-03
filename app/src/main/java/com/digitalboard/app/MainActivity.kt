package com.digitalboard.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private val safeExceptionHandler = CoroutineExceptionHandler { _, err ->
        runOnUiThread {
            try { toast("Action skipped: ${err.message ?: "unexpected error"}") } catch (_: Throwable) {}
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + safeExceptionHandler)
    private lateinit var pdfManager: PdfManager
    private lateinit var pollApi: PollApiClient
    private lateinit var sessionStore: SessionStore
    private val uiPrefs by lazy { getSharedPreferences("digital_board_ui_v4", Context.MODE_PRIVATE) }

    private lateinit var boardCanvas: BoardCanvasView
    private lateinit var welcomeOverlay: View
    private lateinit var zoomBadge: TextView
    private lateinit var popoverBackdrop: View

    private lateinit var btnPen: LinearLayout
    private lateinit var btnHighlight: LinearLayout
    private lateinit var btnEraser: ImageView
    private lateinit var btnSelect: ImageView
    private lateinit var labelPen: TextView
    private lateinit var labelHighlight: TextView
    private lateinit var btnShapes: ImageView
    private lateinit var btnTools: LinearLayout
    private lateinit var btnDeleteObj: ImageView
    private lateinit var btnFill: LinearLayout
    private lateinit var btnZoomLock: LinearLayout
    private lateinit var iconZoomLock: ImageView
    private lateinit var txtLockScreenTitle: TextView
    private lateinit var txtLockScreenSub: TextView
    private lateinit var btnPoll: LinearLayout
    private lateinit var btnPollAnalysis: LinearLayout
    private lateinit var colorDot: View
    private lateinit var fillDot: View
    private lateinit var penPopup: LinearLayout
    private lateinit var highlighterPopup: LinearLayout
    private lateinit var toolsPopup: LinearLayout
    private lateinit var gridToolsBar: LinearLayout
    private lateinit var profileModal: LinearLayout
    private lateinit var txtProfileName: TextView
    private lateinit var txtProfileMobile: TextView
    private lateinit var txtProfilePlanName: TextView
    private lateinit var txtProfilePlanDetails: TextView
    private lateinit var sizeSeek: SeekBar
    private lateinit var sizeValue: TextView

    private lateinit var filePopup: LinearLayout
    private lateinit var txtAccountPlanSub: TextView
    private lateinit var colorPopover: LinearLayout
    private lateinit var colorPopoverTitle: TextView
    private lateinit var pageBgSection: LinearLayout
    private lateinit var customPenColorRow: LinearLayout
    private lateinit var fillPopover: LinearLayout
    private lateinit var customFillColorRow: LinearLayout
    private lateinit var shapesPopover: LinearLayout
    private lateinit var tabShapes2D: TextView
    private lateinit var tabShapes3D: TextView
    private lateinit var shapesGrid2D: GridLayout
    private lateinit var shapesGrid3D: GridLayout
    private lateinit var boardPopup: LinearLayout
    private lateinit var txtZoomPercent: TextView
    private lateinit var galleryDrawer: LinearLayout
    private lateinit var gallerySub: TextView
    private lateinit var galleryBatchBar: LinearLayout
    private lateinit var txtSelectedCount: TextView
    private lateinit var galleryRecycler: RecyclerView
    private var galleryAdapter: PageGalleryAdapter? = null

    // Color Wheel Custom Picker
    private lateinit var customColorModal: LinearLayout
    private lateinit var customColorTitle: TextView
    private lateinit var colorWheelView: ColorWheelView
    private lateinit var customColorPreview: View
    private lateinit var seekVal: SeekBar
    private var customColorForFill = false
    private val customPenColors = mutableListOf<Int>()
    private val customFillColors = mutableListOf<Int>()

    // Image Tools Bar
    private lateinit var imageToolsBar: LinearLayout
    private lateinit var btnImgCrop: TextView

    // Import Mode & Export Progress
    private lateinit var importModeModal: LinearLayout
    private lateinit var exportProgressCard: LinearLayout
    private lateinit var txtExportStatus: TextView
    private lateinit var exportProgressBar: ProgressBar
    private lateinit var txtExportEta: TextView
    private var pendingImportCombine = false

    // Board Timer
    private lateinit var boardTimerPanel: LinearLayout
    private lateinit var txtBoardTimerDisplay: TextView
    private lateinit var btnTimerModeToggle: TextView
    private lateinit var btnTimerStartPause: TextView
    private var timerIsStopwatch = false
    private var timerRunning = false
    private var timerInitialSeconds = 60
    private var timerSeconds = 60
    private var boardTimerJob: Job? = null

    // Polls
    private lateinit var pollCreatePanel: LinearLayout
    private lateinit var pollResultPanel: LinearLayout
    private lateinit var pollResultTitle: TextView
    private lateinit var pollCountdownText: TextView
    private lateinit var pollResultMeta: TextView
    private lateinit var pollBarsContainer: LinearLayout
    private lateinit var pollCreateError: TextView

    // Auth & Plan Gate
    private lateinit var authGateOverlay: View
    private lateinit var authFormCard: View
    private lateinit var planLockCard: View
    private lateinit var tabAuthLogin: TextView
    private lateinit var tabAuthRegister: TextView
    private lateinit var etAuthName: EditText
    private lateinit var etAuthMobile: EditText
    private lateinit var etAuthEmail: EditText
    private lateinit var etAuthPassword: EditText
    private lateinit var txtAuthError: TextView
    private lateinit var btnAuthSubmit: TextView
    private lateinit var txtPlanLockMsg: TextView
    private var isRegisterTab = false

    private val pageSlots = mutableListOf<PageSlot>()
    private val pageDrawings = mutableMapOf<Int, MutableList<DrawItem>>()
    private var currentPageIndex = 0
    private var currentPageBitmap: Bitmap? = null
    private var autoSaveJob: Job? = null
    private var sessionRestoredOnce = false

    private var selectedPollSeconds = 30
    private var selectedPollOptions = 4
    private var activePollEndsAtMs = 0L
    private var pollTimerJob: Job? = null

    private val paletteColors = listOf("#E53935", "#1565C0", "#16834A", "#111827", "#F4C430", "#F97316", "#7C3AED", "#06B6D4", "#FFFFFF")
    private val bgColors = listOf("#FFFFFF", "#FEFCE8", "#EFF6FF", "#111827", "#14532D")
    private val fillColors = listOf("#FFFFFF", "#FEF08A", "#FED7AA", "#FECACA", "#FBCFE8", "#DDD6FE", "#BFDBFE", "#BBF7D0", "#99F6E4", "#E2E8F0", "#E53935", "#2563EB", "#16A34A", "#F4C430", "#7C3AED", "#111827")

    private val openDocLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importDocument(uri, pendingImportCombine)
    }

    private val insertImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) handleInsertImageUri(uri)
    }

    private val exportPdfLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri != null) exportPdf(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        enforceAlwaysFullscreen()
        pdfManager = PdfManager(this)
        pollApi = PollApiClient(this)
        sessionStore = SessionStore(this)
        bindViews()
        loadSavedCustomColors()
        buildColorPopovers()
        buildCustomColorPicker()
        buildShapesPopover()
        setupBoardTimer()
        setupToolbar()
        setupDraggablePolls()
        setupAuthGate()
        updateColorDot(Color.parseColor("#E53935"))
        bootstrapAuth()
    }

    override fun onResume() { super.onResume(); enforceAlwaysFullscreen() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) enforceAlwaysFullscreen() }

    override fun onPause() {
        super.onPause()
        // Immediate power-loss safety save when pausing/backgrounding
        if (pageSlots.isNotEmpty()) {
            scope.launch { sessionStore.save(pdfManager, pageSlots, pageDrawings, currentPageIndex) }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            galleryAdapter?.clearCache()
            ShapeRenderer.clearImageCache()
        }
    }

    private fun scheduleAutoSave() {
        if (pageSlots.isEmpty()) return
        autoSaveJob?.cancel()
        autoSaveJob = scope.launch {
            delay(2000)
            sessionStore.save(pdfManager, pageSlots, pageDrawings, currentPageIndex)
        }
    }

    private fun enforceAlwaysFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.windowToken?.let { imm?.hideSoftInputFromWindow(it, 0) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun circleDrawable(fillColor: Int, borderColor: Int = Color.parseColor("#CBD5E1"), strokePx: Int = dp(1)): GradientDrawable =
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fillColor); setStroke(strokePx, borderColor) }

    private fun roundedTileDrawable(fillColor: Int, borderColor: Int = Color.parseColor("#CBD5E1")): GradientDrawable =
        GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = dp(8).toFloat(); setColor(fillColor); setStroke(dp(1), borderColor) }

    private fun updateColorDot(color: Int) { colorDot.background = circleDrawable(color) }
    private fun updateFillDot(color: Int, enabled: Boolean) {
        fillDot.background = roundedTileDrawable(if (enabled) color else Color.WHITE, if (enabled) Color.parseColor("#94A3B8") else Color.parseColor("#EF4444"))
    }

    private fun bindViews() {
        boardCanvas = findViewById(R.id.boardCanvas)
        welcomeOverlay = findViewById(R.id.welcomeOverlay)
        zoomBadge = findViewById(R.id.zoomBadge)
        popoverBackdrop = findViewById(R.id.popoverBackdrop)
        btnPen = findViewById(R.id.btnPen); btnHighlight = findViewById(R.id.btnHighlight)
        btnEraser = findViewById(R.id.btnEraser); btnSelect = findViewById(R.id.btnSelect)
        labelPen = findViewById(R.id.labelPen); labelHighlight = findViewById(R.id.labelHighlight)
        btnShapes = findViewById(R.id.btnShapes); btnTools = findViewById(R.id.btnTools)
        btnDeleteObj = findViewById(R.id.btnDeleteObj)
        btnFill = findViewById(R.id.btnFill); btnZoomLock = findViewById(R.id.btnZoomLock)
        iconZoomLock = findViewById(R.id.iconZoomLock)
        txtLockScreenTitle = findViewById(R.id.txtLockScreenTitle)
        txtLockScreenSub = findViewById(R.id.txtLockScreenSub)
        btnPoll = findViewById(R.id.btnPoll); btnPollAnalysis = findViewById(R.id.btnPollAnalysis)
        colorDot = findViewById(R.id.colorDot); fillDot = findViewById(R.id.fillDot)
        sizeSeek = findViewById(R.id.sizeSeek); sizeValue = findViewById(R.id.sizeValue)
        penPopup = findViewById(R.id.penPopup)
        highlighterPopup = findViewById(R.id.highlighterPopup)
        toolsPopup = findViewById(R.id.toolsPopup)
        gridToolsBar = findViewById(R.id.gridToolsBar)
        profileModal = findViewById(R.id.profileModal)
        txtProfileName = findViewById(R.id.txtProfileName)
        txtProfileMobile = findViewById(R.id.txtProfileMobile)
        txtProfilePlanName = findViewById(R.id.txtProfilePlanName)
        txtProfilePlanDetails = findViewById(R.id.txtProfilePlanDetails)
        filePopup = findViewById(R.id.filePopup); txtAccountPlanSub = findViewById(R.id.txtAccountPlanSub)
        colorPopover = findViewById(R.id.colorPopover); colorPopoverTitle = findViewById(R.id.colorPopoverTitle)
        pageBgSection = findViewById(R.id.pageBgSection); customPenColorRow = findViewById(R.id.customPenColorRow)
        fillPopover = findViewById(R.id.fillPopover); customFillColorRow = findViewById(R.id.customFillColorRow)
        shapesPopover = findViewById(R.id.shapesPopover); tabShapes2D = findViewById(R.id.tabShapes2D)
        tabShapes3D = findViewById(R.id.tabShapes3D); shapesGrid2D = findViewById(R.id.shapesGrid2D); shapesGrid3D = findViewById(R.id.shapesGrid3D)
        boardPopup = findViewById(R.id.boardPopup); txtZoomPercent = findViewById(R.id.txtZoomPercent)
        galleryDrawer = findViewById(R.id.galleryDrawer); gallerySub = findViewById(R.id.gallerySub)
        galleryBatchBar = findViewById(R.id.galleryBatchBar); txtSelectedCount = findViewById(R.id.txtSelectedCount)
        galleryRecycler = findViewById(R.id.galleryRecycler); galleryRecycler.layoutManager = LinearLayoutManager(this)
        customColorModal = findViewById(R.id.customColorModal); customColorTitle = findViewById(R.id.customColorTitle)
        colorWheelView = findViewById(R.id.colorWheelView); customColorPreview = findViewById(R.id.customColorPreview); seekVal = findViewById(R.id.seekVal)
        imageToolsBar = findViewById(R.id.imageToolsBar); btnImgCrop = findViewById(R.id.btnImgCrop)
        importModeModal = findViewById(R.id.importModeModal)
        exportProgressCard = findViewById(R.id.exportProgressCard); txtExportStatus = findViewById(R.id.txtExportStatus)
        exportProgressBar = findViewById(R.id.exportProgressBar); txtExportEta = findViewById(R.id.txtExportEta)
        boardTimerPanel = findViewById(R.id.boardTimerPanel); txtBoardTimerDisplay = findViewById(R.id.txtBoardTimerDisplay)
        btnTimerModeToggle = findViewById(R.id.btnTimerModeToggle); btnTimerStartPause = findViewById(R.id.btnTimerStartPause)
        pollCreatePanel = findViewById(R.id.pollCreatePanel); pollResultPanel = findViewById(R.id.pollResultPanel)
        pollResultTitle = findViewById(R.id.pollResultTitle); pollCountdownText = findViewById(R.id.pollCountdownText)
        pollResultMeta = findViewById(R.id.pollResultMeta); pollBarsContainer = findViewById(R.id.pollBarsContainer); pollCreateError = findViewById(R.id.pollCreateError)
        authGateOverlay = findViewById(R.id.authGateOverlay); authFormCard = findViewById(R.id.authFormCard); planLockCard = findViewById(R.id.planLockCard)
        tabAuthLogin = findViewById(R.id.tabAuthLogin); tabAuthRegister = findViewById(R.id.tabAuthRegister)
        etAuthName = findViewById(R.id.etAuthName); etAuthMobile = findViewById(R.id.etAuthMobile)
        etAuthEmail = findViewById(R.id.etAuthEmail); etAuthPassword = findViewById(R.id.etAuthPassword)
        txtAuthError = findViewById(R.id.txtAuthError); btnAuthSubmit = findViewById(R.id.btnAuthSubmit); txtPlanLockMsg = findViewById(R.id.txtPlanLockMsg)
    }

    private fun setupAuthGate() {
        fun switchTab(register: Boolean) {
            isRegisterTab = register
            etAuthName.visibility = if (register) View.VISIBLE else View.GONE
            etAuthEmail.visibility = if (register) View.VISIBLE else View.GONE
            btnAuthSubmit.text = if (register) "Create Teacher Account" else "Login to Digital Board"
            txtAuthError.visibility = View.GONE
            tabAuthLogin.setBackgroundResource(if (!register) R.drawable.bg_tab_active else 0)
            tabAuthLogin.setTextColor(Color.parseColor(if (!register) "#2563EB" else "#64748B"))
            tabAuthRegister.setBackgroundResource(if (register) R.drawable.bg_tab_active else 0)
            tabAuthRegister.setTextColor(Color.parseColor(if (register) "#2563EB" else "#64748B"))
        }
        tabAuthLogin.setOnClickListener { switchTab(false) }
        tabAuthRegister.setOnClickListener { switchTab(true) }
        etAuthMobile.setText(pollApi.savedMobile())

        btnAuthSubmit.setOnClickListener {
            hideKeyboard(); txtAuthError.visibility = View.GONE
            val mobile = etAuthMobile.text.toString().trim(); val pass = etAuthPassword.text.toString()
            btnAuthSubmit.isEnabled = false
            btnAuthSubmit.text = if (isRegisterTab) "Creating account..." else "Signing in..."
            scope.launch {
                val res = if (isRegisterTab) pollApi.register(etAuthName.text.toString().trim(), mobile, etAuthEmail.text.toString().trim(), pass)
                else pollApi.login(mobile, pass)
                btnAuthSubmit.isEnabled = true
                btnAuthSubmit.text = if (isRegisterTab) "Create Teacher Account" else "Login to Digital Board"
                res.onSuccess { applyAuthState(it) }
                    .onFailure { txtAuthError.text = it.message ?: "Authentication failed"; txtAuthError.visibility = View.VISIBLE }
            }
        }
        findViewById<View>(R.id.btnRefreshPlan).setOnClickListener {
            toast("Checking plan status...")
            scope.launch { pollApi.refreshStatus().onSuccess { applyAuthState(it) }.onFailure { toast(it.message ?: "Could not refresh plan") } }
        }
        findViewById<View>(R.id.btnPlanLogout).setOnClickListener { performLogout() }
    }

    private fun bootstrapAuth() {
        authGateOverlay.visibility = View.VISIBLE
        if (!pollApi.hasSavedCredentials()) { authFormCard.visibility = View.VISIBLE; planLockCard.visibility = View.GONE; return }
        btnAuthSubmit.isEnabled = false; btnAuthSubmit.text = "Restoring session..."
        scope.launch {
            val res = pollApi.autoLoginIfSaved()
            btnAuthSubmit.isEnabled = true; btnAuthSubmit.text = "Login to Digital Board"
            if (res == null) { authFormCard.visibility = View.VISIBLE; planLockCard.visibility = View.GONE; return@launch }
            res.onSuccess { applyAuthState(it) }.onFailure {
                authFormCard.visibility = View.VISIBLE; planLockCard.visibility = View.GONE
                txtAuthError.text = "Could not connect to rajweb.online. Check internet & login."; txtAuthError.visibility = View.VISIBLE
            }
        }
    }

    private fun applyAuthState(state: AuthState) {
        hideKeyboard(); enforceAlwaysFullscreen()
        if (!state.hasActivePlan) {
            authGateOverlay.visibility = View.VISIBLE; authFormCard.visibility = View.GONE; planLockCard.visibility = View.VISIBLE
            txtPlanLockMsg.text = "Hello ${state.teacherName}, your account does not currently have an active Digital Board plan. Please contact the administrator to activate or renew your plan."
            return
        }
        authGateOverlay.visibility = View.GONE
        val planName = state.plan?.planName ?: "Active Plan"
        val pagesInfo = state.plan?.maxPdfPages?.let { " · Max $it pages" } ?: " · Unlimited pages"
        txtAccountPlanSub.text = "${state.teacherName} · $planName$pagesInfo"
        refreshPollResults()
        if (!sessionRestoredOnce) {
            sessionRestoredOnce = true
            restoreAutoSavedSession()
        }
    }

    private fun restoreAutoSavedSession() {
        scope.launch {
            val restored = sessionStore.load() ?: return@launch
            for ((docId, file) in restored.docs) {
                pdfManager.restoreStoredDocument(docId, file)
            }
            pageSlots.clear(); pageSlots.addAll(restored.slots)
            pageDrawings.clear(); pageDrawings.putAll(restored.drawings)
            currentPageIndex = restored.currentPageIndex.coerceIn(0, max(0, pageSlots.lastIndex))
            welcomeOverlay.visibility = View.GONE
            refreshGalleryAdapter()
            renderCurrentPage(true)
            toast("Restored previous session (Page ${currentPageIndex + 1})")
        }
    }

    private fun performLogout() {
        closeAllPopovers()
        scope.launch {
            pollApi.logout(); etAuthPassword.setText("")
            authGateOverlay.visibility = View.VISIBLE; authFormCard.visibility = View.VISIBLE; planLockCard.visibility = View.GONE
            toast("Logged out")
        }
    }

    // Color Wheel Custom Picker
    private fun loadSavedCustomColors() {
        customPenColors.clear(); customFillColors.clear()
        uiPrefs.getString("custom_pen", "")?.split(",")?.mapNotNull { it.toIntOrNull() }?.let { customPenColors.addAll(it) }
        uiPrefs.getString("custom_fill", "")?.split(",")?.mapNotNull { it.toIntOrNull() }?.let { customFillColors.addAll(it) }
    }

    private fun saveCustomColors() {
        uiPrefs.edit().putString("custom_pen", customPenColors.takeLast(5).joinToString(",")).putString("custom_fill", customFillColors.takeLast(4).joinToString(",")).apply()
    }

    private fun renderCustomColorRows() {
        customPenColorRow.removeAllViews()
        for (c in customPenColors.takeLast(5)) {
            customPenColorRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(3), 0, dp(3), 0) }
                background = circleDrawable(c)
                setOnClickListener {
                    boardCanvas.activeColor = c; updateColorDot(c)
                    if (boardCanvas.selectedItem != null) boardCanvas.updateSelectedColor(c)
                    closeAllPopovers()
                }
            })
        }
        customFillColorRow.removeAllViews()
        for (c in customFillColors.takeLast(4)) {
            customFillColorRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(24)).apply { setMargins(dp(3), 0, dp(3), 0) }
                background = roundedTileDrawable(c)
                setOnClickListener { boardCanvas.updateSelectedFill(true, c); updateFillDot(c, true); closeAllPopovers() }
            })
        }
    }

    private fun buildCustomColorPicker() {
        fun refreshPreview(col: Int) { customColorPreview.background = roundedTileDrawable(col, Color.parseColor("#CBD5E1")) }
        colorWheelView.onColorChanged = { col -> refreshPreview(col) }
        seekVal.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) { colorWheelView.setBrightness((p.coerceAtLeast(8)) / 100f) }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        refreshPreview(colorWheelView.getCurrentColor())
        findViewById<View>(R.id.btnCloseCustomColor).setOnClickListener { closeAllPopovers() }
        findViewById<View>(R.id.btnApplyCustomColor).setOnClickListener {
            val chosen = colorWheelView.getCurrentColor()
            if (customColorForFill) {
                if (chosen !in customFillColors) customFillColors.add(chosen)
                boardCanvas.updateSelectedFill(true, chosen); updateFillDot(chosen, true)
            } else {
                if (chosen !in customPenColors) customPenColors.add(chosen)
                boardCanvas.activeColor = chosen; updateColorDot(chosen)
                if (boardCanvas.selectedItem != null) boardCanvas.updateSelectedColor(chosen)
            }
            saveCustomColors(); renderCustomColorRows(); closeAllPopovers()
        }
        renderCustomColorRows()
    }

    private fun setupBoardTimer() {
        makePanelDraggable(boardTimerPanel, findViewById(R.id.boardTimerHandle))
        val presets = listOf(30 to "30s", 60 to "1m", 120 to "2m", 300 to "5m", 600 to "10m")
        val presetRow = findViewById<LinearLayout>(R.id.timerPresetRow)
        for ((sec, label) in presets) {
            presetRow.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                setBackgroundResource(R.drawable.bg_dock_btn); gravity = Gravity.CENTER; text = label; textSize = 11f
                setTextColor(Color.parseColor("#34445A")); setTypeface(typeface, android.graphics.Typeface.BOLD)
                setOnClickListener {
                    timerIsStopwatch = false; btnTimerModeToggle.text = "Countdown"; stopBoardTimerLoop()
                    timerInitialSeconds = sec; timerSeconds = sec; updateBoardTimerDisplay()
                }
            })
        }
        btnTimerModeToggle.setOnClickListener {
            stopBoardTimerLoop(); timerIsStopwatch = !timerIsStopwatch
            btnTimerModeToggle.text = if (timerIsStopwatch) "Stopwatch" else "Countdown"
            timerSeconds = if (timerIsStopwatch) 0 else timerInitialSeconds; updateBoardTimerDisplay()
        }
        findViewById<View>(R.id.btnTimerMinus30).setOnClickListener { timerSeconds = max(0, timerSeconds - 30); if (!timerRunning && !timerIsStopwatch) timerInitialSeconds = max(10, timerSeconds); updateBoardTimerDisplay() }
        findViewById<View>(R.id.btnTimerPlus30).setOnClickListener { timerSeconds += 30; if (!timerRunning && !timerIsStopwatch) timerInitialSeconds = timerSeconds; updateBoardTimerDisplay() }
        btnTimerStartPause.setOnClickListener { if (timerRunning) stopBoardTimerLoop() else { if (!timerIsStopwatch && timerSeconds <= 0) timerSeconds = timerInitialSeconds; startBoardTimerLoop() } }
        findViewById<View>(R.id.btnTimerStop).setOnClickListener { stopBoardTimerLoop(); timerSeconds = if (timerIsStopwatch) 0 else timerInitialSeconds; updateBoardTimerDisplay() }
        findViewById<View>(R.id.btnTimerNew).setOnClickListener { stopBoardTimerLoop(); timerIsStopwatch = false; btnTimerModeToggle.text = "Countdown"; timerInitialSeconds = 60; timerSeconds = 60; updateBoardTimerDisplay() }
        findViewById<View>(R.id.btnCloseBoardTimer).setOnClickListener { stopBoardTimerLoop(); boardTimerPanel.visibility = View.GONE }
        updateBoardTimerDisplay()
    }

    private fun startBoardTimerLoop() {
        timerRunning = true; btnTimerStartPause.text = "Pause"; boardTimerJob?.cancel()
        boardTimerJob = scope.launch {
            while (isActive && timerRunning) {
                delay(1000)
                if (timerIsStopwatch) { timerSeconds++; updateBoardTimerDisplay() }
                else {
                    if (timerSeconds > 0) timerSeconds--; updateBoardTimerDisplay()
                    if (timerSeconds <= 0) {
                        stopBoardTimerLoop()
                        try { ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(ToneGenerator.TONE_PROP_BEEP2, 500) } catch (_: Exception) {}
                        toast("Time's up!"); break
                    }
                }
            }
        }
    }

    private fun stopBoardTimerLoop() { timerRunning = false; boardTimerJob?.cancel(); btnTimerStartPause.text = "Start" }
    private fun updateBoardTimerDisplay() {
        txtBoardTimerDisplay.text = String.format("%02d:%02d", timerSeconds / 60, timerSeconds % 60)
        txtBoardTimerDisplay.setTextColor(Color.parseColor(if (!timerIsStopwatch && timerSeconds in 1..10) "#DC2626" else "#182538"))
    }

    private fun closeAllPopovers() {
        filePopup.visibility = View.GONE; colorPopover.visibility = View.GONE; fillPopover.visibility = View.GONE
        shapesPopover.visibility = View.GONE; boardPopup.visibility = View.GONE; galleryDrawer.visibility = View.GONE
        customColorModal.visibility = View.GONE; importModeModal.visibility = View.GONE
        penPopup.visibility = View.GONE; highlighterPopup.visibility = View.GONE
        toolsPopup.visibility = View.GONE; profileModal.visibility = View.GONE
        popoverBackdrop.visibility = View.GONE
    }

    private fun togglePopover(target: View) {
        val wasVisible = target.visibility == View.VISIBLE
        closeAllPopovers()
        if (!wasVisible) { target.visibility = View.VISIBLE; popoverBackdrop.visibility = View.VISIBLE }
    }

    private fun buildColorPopovers() {
        val colorRow = findViewById<LinearLayout>(R.id.colorSwatchRow)
        for (hex in paletteColors) {
            val c = Color.parseColor(hex)
            colorRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { setMargins(dp(4), 0, dp(4), 0) }
                background = circleDrawable(c)
                setOnClickListener {
                    boardCanvas.activeColor = c; updateColorDot(c)
                    if (boardCanvas.selectedItem != null) boardCanvas.updateSelectedColor(c)
                    closeAllPopovers()
                }
            })
        }
        val bgRow = findViewById<LinearLayout>(R.id.bgSwatchRow)
        for (hex in bgColors) {
            val c = Color.parseColor(hex)
            bgRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(4), 0, dp(4), 0) }
                background = circleDrawable(c)
                setOnClickListener {
                    if (pageSlots.isNotEmpty() && pageSlots[currentPageIndex].docId == null) {
                        pageSlots[currentPageIndex].bgColor = c; renderCurrentPage(resetZoom = false); scheduleAutoSave()
                    }
                    closeAllPopovers()
                }
            })
        }
        val fillGrid = findViewById<GridLayout>(R.id.fillSwatchGrid)
        for (hex in fillColors) {
            val c = Color.parseColor(hex)
            fillGrid.addView(View(this).apply {
                layoutParams = GridLayout.LayoutParams().apply { width = dp(46); height = dp(30); setMargins(dp(4), dp(4), dp(4), dp(4)) }
                background = roundedTileDrawable(c)
                setOnClickListener { boardCanvas.updateSelectedFill(true, c); updateFillDot(c, true); closeAllPopovers() }
            })
        }
        findViewById<View>(R.id.btnNoFill).setOnClickListener { boardCanvas.updateSelectedFill(false, Color.TRANSPARENT); updateFillDot(Color.WHITE, false); closeAllPopovers() }
        findViewById<View>(R.id.btnAddCustomPenColor).setOnClickListener { customColorForFill = false; customColorTitle.text = "Pick Custom Pen / Border Color"; togglePopover(customColorModal) }
        findViewById<View>(R.id.btnAddCustomFillColor).setOnClickListener { customColorForFill = true; customColorTitle.text = "Pick Custom Shape Fill Color"; togglePopover(customColorModal) }
    }

    private fun buildShapesPopover() {
        val shapes2D = listOf(Triple("／", "Line", ToolType.LINE), Triple("➜", "Arrow", ToolType.ARROW), Triple("◯", "Circle / Ellipse", ToolType.ELLIPSE), Triple("□", "Rectangle", ToolType.RECT), Triple("▢", "Rounded Rect", ToolType.ROUND_RECT), Triple("△", "Triangle", ToolType.TRIANGLE), Triple("◇", "Diamond", ToolType.DIAMOND), Triple("▦", "Grid", ToolType.GRID))
        val shapes3D = listOf(Triple("⬡", "Cube", ToolType.CUBE), Triple("▱", "Cuboid", ToolType.CUBOID), Triple("▤", "Cylinder", ToolType.CYLINDER), Triple("◎", "Hollow Cylinder", ToolType.HOLLOW_CYLINDER), Triple("△", "Cone", ToolType.CONE), Triple("⏢", "Frustum", ToolType.FRUSTUM), Triple("◉", "Gola (Sphere)", ToolType.SPHERE), Triple("◒", "Half Gola", ToolType.HEMISPHERE))
        fun addShapeItem(grid: GridLayout, icon: String, label: String, tool: ToolType) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_popup_item); setPadding(dp(8), dp(7), dp(8), dp(7))
                layoutParams = GridLayout.LayoutParams().apply { width = 0; height = dp(44); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(dp(3), dp(3), dp(3), dp(3)) }
                setOnClickListener { selectTool(tool); closeAllPopovers() }
            }
            val badge = TextView(this).apply { layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)); setBackgroundResource(R.drawable.bg_icon_badge); gravity = Gravity.CENTER; text = icon; textSize = 15f; setTextColor(Color.parseColor("#315FAE")) }
            val title = TextView(this).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }; text = label; textSize = 11f; setTextColor(Color.parseColor("#34445A")); setTypeface(typeface, android.graphics.Typeface.BOLD) }
            row.addView(badge); row.addView(title); grid.addView(row)
        }
        shapes2D.forEach { addShapeItem(shapesGrid2D, it.first, it.second, it.third) }
        shapes3D.forEach { addShapeItem(shapesGrid3D, it.first, it.second, it.third) }
        tabShapes2D.setOnClickListener { shapesGrid2D.visibility = View.VISIBLE; shapesGrid3D.visibility = View.GONE; tabShapes2D.setBackgroundResource(R.drawable.bg_tab_active); tabShapes2D.setTextColor(Color.parseColor("#2563EB")); tabShapes3D.background = null; tabShapes3D.setTextColor(Color.parseColor("#64748B")) }
        tabShapes3D.setOnClickListener { shapesGrid2D.visibility = View.GONE; shapesGrid3D.visibility = View.VISIBLE; tabShapes3D.setBackgroundResource(R.drawable.bg_tab_active); tabShapes3D.setTextColor(Color.parseColor("#2563EB")); tabShapes2D.background = null; tabShapes2D.setTextColor(Color.parseColor("#64748B")) }
        findViewById<View>(R.id.btnInsertImage).setOnClickListener {
            closeAllPopovers()
            if (pageSlots.isEmpty()) startBlankBoard()
            insertImageLauncher.launch(arrayOf("image/*"))
        }
        findViewById<View>(R.id.btnOpenBoardTimer).setOnClickListener { closeAllPopovers(); boardTimerPanel.visibility = View.VISIBLE }
    }

    private fun launchDocPicker(combine: Boolean) {
        pendingImportCombine = combine
        openDocLauncher.launch(arrayOf("application/pdf"))
    }

    private fun requestImportFlow() {
        closeAllPopovers()
        if (pageSlots.isEmpty()) launchDocPicker(combine = false)
        else togglePopover(importModeModal)
    }

    private fun handleInsertImageUri(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            try {
                val imgDir = File(filesDir, "autosave_session/images").apply { mkdirs() }
                val dest = File(imgDir, "img_${UUID.randomUUID().toString().take(8)}.png")
                contentResolver.openInputStream(uri)?.use { ins -> FileOutputStream(dest).use { out -> ins.copyTo(out, 32768) } }
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(dest.absolutePath, opts)
                val iw = max(100, opts.outWidth); val ih = max(100, opts.outHeight)
                withContext(Dispatchers.Main) {
                    boardCanvas.insertImage(dest.absolutePath, iw, ih)
                    selectTool(ToolType.SELECT)
                    scheduleAutoSave()
                    toast("Image inserted — drag, resize, rotate, flip or crop")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { toast("Could not insert image: ${e.message}") }
            }
        }
    }

    private fun setupToolbar() {
        popoverBackdrop.setOnClickListener { closeAllPopovers() }
        findViewById<View>(R.id.btnWelcomeImport).setOnClickListener { launchDocPicker(combine = false) }
        findViewById<View>(R.id.btnWelcomeBlank).setOnClickListener { startBlankBoard() }
        findViewById<View>(R.id.btnFile).setOnClickListener { togglePopover(filePopup) }
        findViewById<View>(R.id.actImportPdf).setOnClickListener { requestImportFlow() }
        findViewById<View>(R.id.btnImportFresh).setOnClickListener { closeAllPopovers(); launchDocPicker(combine = false) }
        findViewById<View>(R.id.btnImportCombine).setOnClickListener { closeAllPopovers(); launchDocPicker(combine = true) }
        findViewById<View>(R.id.btnImportCancel).setOnClickListener { closeAllPopovers() }
        findViewById<View>(R.id.actExportPdf).setOnClickListener { closeAllPopovers(); if (pageSlots.isEmpty()) toast("Open a PDF or blank board first") else exportPdfLauncher.launch("annotated-board.pdf") }
        findViewById<View>(R.id.actProfile).setOnClickListener { openProfileModal() }
        findViewById<View>(R.id.btnCloseProfile).setOnClickListener { closeAllPopovers() }
        findViewById<View>(R.id.btnProfileLogout).setOnClickListener { closeAllPopovers(); performLogout() }
        btnTools.setOnClickListener { togglePopover(toolsPopup) }
        setupPenAndHighlighterPopups()
        findViewById<View>(R.id.btnGridRowAbove).setOnClickListener { boardCanvas.expandSelectedGrid("row_above") }
        findViewById<View>(R.id.btnGridRowBelow).setOnClickListener { boardCanvas.expandSelectedGrid("row_below") }
        findViewById<View>(R.id.btnGridColLeft).setOnClickListener { boardCanvas.expandSelectedGrid("col_left") }
        findViewById<View>(R.id.btnGridColRight).setOnClickListener { boardCanvas.expandSelectedGrid("col_right") }

        btnPen.setOnClickListener {
            if (boardCanvas.activeTool == ToolType.PEN) {
                togglePopover(penPopup)
            } else {
                selectTool(ToolType.PEN)
                togglePopover(penPopup)
            }
        }
        btnHighlight.setOnClickListener {
            if (boardCanvas.activeTool == ToolType.HIGHLIGHTER) {
                togglePopover(highlighterPopup)
            } else {
                selectTool(ToolType.HIGHLIGHTER)
                togglePopover(highlighterPopup)
            }
        }
        btnEraser.setOnClickListener { closeAllPopovers(); selectTool(ToolType.ERASER) }
        btnSelect.setOnClickListener { closeAllPopovers(); selectTool(ToolType.SELECT) }
        btnShapes.setOnClickListener { togglePopover(shapesPopover) }

        findViewById<View>(R.id.btnColor).setOnClickListener {
            pageBgSection.visibility = if (pageSlots.isNotEmpty() && pageSlots[currentPageIndex].docId == null) View.VISIBLE else View.GONE
            colorPopoverTitle.text = if (boardCanvas.selectedItem != null) "BORDER COLOR" else "PEN / SHAPE COLOR"
            togglePopover(colorPopover)
        }
        btnFill.setOnClickListener { togglePopover(fillPopover) }
        btnDeleteObj.setOnClickListener { boardCanvas.deleteSelected() }
        findViewById<View>(R.id.btnUndo).setOnClickListener { boardCanvas.undo() }
        findViewById<View>(R.id.btnRedo).setOnClickListener { boardCanvas.redo() }
        findViewById<View>(R.id.btnClear).setOnClickListener { boardCanvas.clearPage() }
        btnZoomLock.setOnClickListener {
            boardCanvas.zoomLocked = !boardCanvas.zoomLocked; syncZoomLockButton()
            toast(if (boardCanvas.zoomLocked) "Zoom locked — 2-finger zoom OFF" else "Zoom unlocked — 2-finger zoom ON")
        }

        // Image Action Bar controls
        findViewById<View>(R.id.btnImgFlipH).setOnClickListener { boardCanvas.flipSelectedImage(true) }
        findViewById<View>(R.id.btnImgFlipV).setOnClickListener { boardCanvas.flipSelectedImage(false) }
        btnImgCrop.setOnClickListener {
            boardCanvas.isCropMode = !boardCanvas.isCropMode
            btnImgCrop.text = if (boardCanvas.isCropMode) "✓ Done" else "✂ Crop"
            toast(if (boardCanvas.isCropMode) "Drag orange edge handles to crop" else "Crop applied")
        }
        findViewById<View>(R.id.btnImgResetCrop).setOnClickListener {
            boardCanvas.resetSelectedImageCrop()
            btnImgCrop.text = "✂ Crop"
            toast("Crop reset")
        }

        findViewById<View>(R.id.btnPrev).setOnClickListener { goToPage(currentPageIndex - 1) }
        findViewById<View>(R.id.btnNext).setOnClickListener { goToPage(currentPageIndex + 1) }
        findViewById<View>(R.id.btnGallery).setOnClickListener { openGalleryDrawer() }
        findViewById<View>(R.id.btnCloseGallery).setOnClickListener { closeAllPopovers() }
        findViewById<View>(R.id.btnBoardMenu).setOnClickListener { txtZoomPercent.text = "${boardCanvas.currentZoomPercent()}%"; togglePopover(boardPopup) }

        findViewById<View>(R.id.btnSelectAllPages).setOnClickListener { galleryAdapter?.selectAll() }
        findViewById<View>(R.id.btnClearPageSel).setOnClickListener { galleryAdapter?.clearSelection() }
        findViewById<View>(R.id.btnBatchMoveUp).setOnClickListener { batchMovePages(-1) }
        findViewById<View>(R.id.btnBatchMoveDown).setOnClickListener { batchMovePages(1) }
        findViewById<View>(R.id.btnBatchCopy).setOnClickListener { batchCopyPages() }
        findViewById<View>(R.id.btnBatchDelete).setOnClickListener { batchDeletePages() }

        findViewById<View>(R.id.btnZoomOut).setOnClickListener { boardCanvas.setZoomPercent((boardCanvas.currentZoomPercent() - 15).toFloat()); txtZoomPercent.text = "${boardCanvas.currentZoomPercent()}%" }
        findViewById<View>(R.id.btnZoomIn).setOnClickListener { boardCanvas.setZoomPercent((boardCanvas.currentZoomPercent() + 15).toFloat()); txtZoomPercent.text = "${boardCanvas.currentZoomPercent()}%" }
        findViewById<View>(R.id.actFitWindow).setOnClickListener { boardCanvas.fitToWindow(); txtZoomPercent.text = "100%"; closeAllPopovers(); toast("Fitted to full board screen") }
        findViewById<View>(R.id.actAddBlank).setOnClickListener { closeAllPopovers(); insertBlankPage() }

        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val sz = (progress + 1).toFloat(); sizeValue.text = sz.toInt().toString()
                boardCanvas.activeStrokeWidth = sz; if (boardCanvas.selectedItem != null) boardCanvas.updateSelectedStrokeWidth(sz)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        boardCanvas.onItemsMutated = { scheduleAutoSave() }
        boardCanvas.onBoardTouchDown = { closeAllPopovers() }

        boardCanvas.onSelectionChanged = { item ->
            btnDeleteObj.visibility = if (item != null) View.VISIBLE else View.GONE
            val showFill = item != null && item.isFillable()
            btnFill.visibility = if (showFill) View.VISIBLE else View.GONE
            if (showFill && item != null) updateFillDot(item.fillColor, item.fillEnabled)
            imageToolsBar.visibility = if (item != null && item.isImage()) View.VISIBLE else View.GONE
            gridToolsBar.visibility = if (item != null && item.isGrid()) View.VISIBLE else View.GONE
            btnImgCrop.text = if (boardCanvas.isCropMode) "✓ Done" else "✂ Crop"
            if (item != null) updateColorDot(item.color) else updateColorDot(boardCanvas.activeColor)
        }
        boardCanvas.onZoomChanged = { scale ->
            val pct = "${(scale * 100f).roundToInt()}%"; txtZoomPercent.text = pct; zoomBadge.text = pct
            zoomBadge.visibility = View.VISIBLE; zoomBadge.removeCallbacks(hideZoomBadgeRunnable); zoomBadge.postDelayed(hideZoomBadgeRunnable, 900)
        }
        boardCanvas.onBoardSizeChanged = { _, _ -> if (pageSlots.isNotEmpty()) renderCurrentPage(resetZoom = false) }
    }

    private val hideZoomBadgeRunnable = Runnable { zoomBadge.visibility = View.GONE }

    private fun syncZoomLockButton() {
        btnZoomLock.setBackgroundResource(if (boardCanvas.zoomLocked) R.drawable.bg_dock_btn_locked else R.drawable.bg_popup_item)
        iconZoomLock.setImageResource(if (boardCanvas.zoomLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
        txtLockScreenTitle.text = if (boardCanvas.zoomLocked) "Screen Locked" else "Lock Screen"
        txtLockScreenSub.text = if (boardCanvas.zoomLocked) "Locked · Tap to unlock pan/zoom" else "Unlocked · Tap to lock pan/zoom"
    }

    private fun selectTool(tool: ToolType) {
        boardCanvas.activeTool = tool
        val labeled = listOf(Triple(btnPen, labelPen, ToolType.PEN), Triple(btnHighlight, labelHighlight, ToolType.HIGHLIGHTER))
        for ((c, l, t) in labeled) {
            val active = (tool == t)
            c.setBackgroundResource(if (active) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
            l.setTextColor(Color.parseColor(if (active) "#1D55C5" else "#34445A"))
        }
        btnEraser.setBackgroundResource(if (tool == ToolType.ERASER) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
        btnSelect.setBackgroundResource(if (tool == ToolType.SELECT) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
        btnShapes.setBackgroundResource(if (tool !in setOf(ToolType.PEN, ToolType.HIGHLIGHTER, ToolType.ERASER, ToolType.SELECT)) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
    }

    private fun openProfileModal() {
        val st = pollApi.authState
        if (st != null) {
            txtProfileName.text = st.teacherName.ifBlank { "Teacher" }
            txtProfileMobile.text = "Mobile: ${st.mobile}  ·  ID: ${st.publicSlug}"
            val plan = st.plan
            if (plan != null) {
                txtProfilePlanName.text = "${plan.planName} (${plan.planCode})"
                val maxPages = plan.maxPdfPages?.toString() ?: "Unlimited"
                val maxPolls = plan.maxPollsPerMonth?.toString() ?: "Unlimited"
                val exp = plan.endsAt ?: "Active"
                txtProfilePlanDetails.text = "Max PDF Pages: $maxPages\nMax Polls / Month: $maxPolls\nValid Until: $exp"
            } else {
                txtProfilePlanName.text = "No Active Plan"
                txtProfilePlanDetails.text = "Please activate a plan on rajweb.online/board/dbv14."
            }
        }
        togglePopover(profileModal)
    }

    private fun setupPenAndHighlighterPopups() {
        val penBtns = listOf(
            findViewById<TextView>(R.id.btnPenNormal) to StrokeStyle.NORMAL,
            findViewById<TextView>(R.id.btnPenCalligraphy) to StrokeStyle.CALLIGRAPHY,
            findViewById<TextView>(R.id.btnPenDashed) to StrokeStyle.DASHED,
            findViewById<TextView>(R.id.btnPenLaser) to StrokeStyle.LASER,
            findViewById<TextView>(R.id.btnPenMarker) to StrokeStyle.MARKER
        )
        fun refreshPenStyles() {
            for ((tv, st) in penBtns) {
                val active = boardCanvas.activePenStyle == st
                tv.setBackgroundResource(if (active) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
                tv.setTextColor(Color.parseColor(if (active) "#1D55C5" else "#34445A"))
            }
        }
        for ((tv, st) in penBtns) {
            tv.setOnClickListener {
                boardCanvas.activePenStyle = st
                selectTool(ToolType.PEN)
                refreshPenStyles()
                closeAllPopovers()
            }
        }

        val hlBtns = listOf(
            findViewById<TextView>(R.id.btnHlClassic) to StrokeStyle.HL_CLASSIC,
            findViewById<TextView>(R.id.btnHlChisel) to StrokeStyle.HL_CHISEL,
            findViewById<TextView>(R.id.btnHlUnderline) to StrokeStyle.HL_UNDERLINE,
            findViewById<TextView>(R.id.btnHlGlow) to StrokeStyle.HL_GLOW
        )
        fun refreshHlStyles() {
            for ((tv, st) in hlBtns) {
                val active = boardCanvas.activeHighlighterStyle == st
                tv.setBackgroundResource(if (active) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
                tv.setTextColor(Color.parseColor(if (active) "#1D55C5" else "#34445A"))
            }
        }
        for ((tv, st) in hlBtns) {
            tv.setOnClickListener {
                boardCanvas.activeHighlighterStyle = st
                selectTool(ToolType.HIGHLIGHTER)
                refreshHlStyles()
                closeAllPopovers()
            }
        }
        refreshPenStyles()
        refreshHlStyles()
    }

    private fun startBlankBoard() {
        pageSlots.clear(); pageDrawings.clear(); pageSlots.add(PageSlot(null, null, Color.parseColor("#111827")))
        currentPageIndex = 0; welcomeOverlay.visibility = View.GONE; refreshGalleryAdapter(); renderCurrentPage(true); scheduleAutoSave()
    }

    private fun queryFileMeta(uri: Uri): Pair<String, Long> {
        var name = "document.pdf"; var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0) name = c.getString(nIdx) ?: name
                if (sIdx >= 0) size = c.getLong(sIdx)
            }
        }
        return name to size
    }

    private fun importDocument(uri: Uri, combineAfterCurrent: Boolean) {
        if (pollApi.authState?.hasActivePlan != true) { toast("Active plan required to open files"); return }
        val (fname, fsize) = queryFileMeta(uri)
        toast("Loading PDF...")

        scope.launch {
            try {
                if (!combineAfterCurrent) {
                    galleryAdapter?.clearCache()
                    pdfManager.clearAllDocuments(deleteFiles = true)
                    sessionStore.clear()
                }
                val info = pdfManager.openDocument(uri)
                if (info.pageCount <= 0) { toast("No slides/pages found in file"); return@launch }

                val totalAfter = if (combineAfterCurrent) pageSlots.size + info.pageCount else info.pageCount
                val maxPages = pollApi.authState?.plan?.maxPdfPages
                if (maxPages != null && totalAfter > maxPages) {
                    toast("Your plan allows up to $maxPages pages total (result would be $totalAfter pages).")
                    return@launch
                }

                val newSlots = (0 until info.pageCount).map { PageSlot(info.docId, it, Color.WHITE) }
                if (!combineAfterCurrent || pageSlots.isEmpty()) {
                    pageSlots.clear(); pageDrawings.clear()
                    pageSlots.addAll(newSlots)
                    currentPageIndex = 0
                } else {
                    val insertAt = currentPageIndex + 1
                    val shifted = mutableMapOf<Int, MutableList<DrawItem>>()
                    for ((k, v) in pageDrawings) shifted[if (k >= insertAt) k + newSlots.size else k] = v
                    pageDrawings.clear(); pageDrawings.putAll(shifted)
                    pageSlots.addAll(insertAt, newSlots)
                    currentPageIndex = insertAt
                }
                welcomeOverlay.visibility = View.GONE
                refreshGalleryAdapter()
                renderCurrentPage(true)
                scheduleAutoSave()
                toast(if (combineAfterCurrent) "Inserted ${info.pageCount} pages after current slide" else "Opened ${info.pageCount} pages in HD")
                pollApi.logPdfUsage(fname, info.pageCount, fsize)
            } catch (e: Exception) {
                toast("Import failed: ${e.message}")
            }
        }
    }

    private fun openGalleryDrawer() {
        if (pageSlots.isEmpty()) { toast("Import a PDF or start a blank board first"); return }
        gallerySub.text = "${pageSlots.size} page${if (pageSlots.size == 1) "" else "s"}"
        refreshGalleryAdapter()
        togglePopover(galleryDrawer)
        galleryRecycler.scrollToPosition(currentPageIndex)
    }

    private fun scrollGalleryToCurrent() {
        galleryRecycler.post {
            val lm = galleryRecycler.layoutManager as? LinearLayoutManager
            if (lm != null) lm.scrollToPositionWithOffset(currentPageIndex, dp(36))
            else galleryRecycler.scrollToPosition(currentPageIndex)
        }
    }

    private fun refreshGalleryAdapter(preserveScroll: Boolean = true) {
        if (galleryAdapter == null) {
            galleryAdapter = PageGalleryAdapter(
                scope, pdfManager, pageSlots, pageDrawings,
                boardSizeProvider = { max(1, boardCanvas.width) to max(1, boardCanvas.height) },
                currentIndex = currentPageIndex,
                onSelect = { closeAllPopovers(); goToPage(it) },
                onDuplicate = { duplicatePage(it) },
                onDelete = { deletePage(it) },
                onSelectionChanged = { selected ->
                    galleryBatchBar.visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
                    txtSelectedCount.text = "${selected.size} selected"
                }
            )
            galleryRecycler.adapter = galleryAdapter
        } else {
            galleryAdapter?.clearSelection()
            galleryAdapter?.updateCurrent(currentPageIndex)
        }
        galleryBatchBar.visibility = View.GONE
        gallerySub.text = "${pageSlots.size} page${if (pageSlots.size == 1) "" else "s"}"
        if (preserveScroll) scrollGalleryToCurrent()
    }

    private fun batchMovePages(direction: Int) {
        val adapter = galleryAdapter ?: return
        val sel = adapter.selectedIndices.sorted(); if (sel.isEmpty()) return
        val paired = pageSlots.indices.map { i -> Triple(pageSlots[i], pageDrawings[i] ?: mutableListOf(), i in sel) }.toMutableList()
        if (direction < 0) {
            if (sel.first() == 0) return
            for (i in 1 until paired.size) if (paired[i].third && !paired[i - 1].third) { val tmp = paired[i - 1]; paired[i - 1] = paired[i]; paired[i] = tmp }
        } else {
            if (sel.last() == paired.lastIndex) return
            for (i in paired.lastIndex - 1 downTo 0) if (paired[i].third && !paired[i + 1].third) { val tmp = paired[i + 1]; paired[i + 1] = paired[i]; paired[i] = tmp }
        }
        pageSlots.clear(); pageDrawings.clear(); val newSel = mutableListOf<Int>()
        paired.forEachIndexed { idx, t -> pageSlots.add(t.first); pageDrawings[idx] = t.second; if (t.third) newSel.add(idx) }
        currentPageIndex = newSel.firstOrNull() ?: currentPageIndex.coerceIn(0, pageSlots.lastIndex)
        refreshGalleryAdapter(); galleryAdapter?.setSelection(newSel); renderCurrentPage(true); scheduleAutoSave()
    }

    private fun batchCopyPages() {
        val adapter = galleryAdapter ?: return
        val sel = adapter.selectedIndices.sorted(); if (sel.isEmpty()) return
        val insertAt = sel.last() + 1
        val copiedSlots = sel.map { pageSlots[it].copy() }
        val copiedDrawings = sel.map { idx -> (pageDrawings[idx] ?: mutableListOf()).map { it.deepCopy() }.toMutableList() }
        val combinedSlots = pageSlots.toMutableList()
        val combinedDrawings = pageSlots.indices.map { pageDrawings[it] ?: mutableListOf() }.toMutableList()
        combinedSlots.addAll(insertAt, copiedSlots); combinedDrawings.addAll(insertAt, copiedDrawings)
        pageSlots.clear(); pageSlots.addAll(combinedSlots); pageDrawings.clear()
        combinedDrawings.forEachIndexed { idx, list -> pageDrawings[idx] = list }
        currentPageIndex = insertAt; refreshGalleryAdapter(); renderCurrentPage(true); scheduleAutoSave(); toast("Copied ${sel.size} page(s)")
    }

    private fun batchDeletePages() {
        val adapter = galleryAdapter ?: return
        val sel = adapter.selectedIndices.toSet(); if (sel.isEmpty()) return
        if (sel.size >= pageSlots.size) { toast("At least 1 page must remain"); return }
        val keptSlots = mutableListOf<PageSlot>(); val keptDrawings = mutableListOf<MutableList<DrawItem>>()
        for (i in pageSlots.indices) if (i !in sel) { keptSlots.add(pageSlots[i]); keptDrawings.add(pageDrawings[i] ?: mutableListOf()) }
        pageSlots.clear(); pageSlots.addAll(keptSlots); pageDrawings.clear()
        keptDrawings.forEachIndexed { idx, list -> pageDrawings[idx] = list }
        currentPageIndex = currentPageIndex.coerceIn(0, pageSlots.lastIndex)
        refreshGalleryAdapter(); renderCurrentPage(true); scheduleAutoSave(); toast("Deleted ${sel.size} page(s)")
    }

    private fun duplicatePage(index: Int) {
        if (index !in pageSlots.indices) return
        val insertAt = index + 1; pageSlots.add(insertAt, pageSlots[index].copy())
        val shifted = mutableMapOf<Int, MutableList<DrawItem>>()
        for ((k, v) in pageDrawings) shifted[if (k >= insertAt) k + 1 else k] = v
        shifted[insertAt] = pageDrawings[index]?.map { it.deepCopy() }?.toMutableList() ?: mutableListOf()
        pageDrawings.clear(); pageDrawings.putAll(shifted); currentPageIndex = insertAt
        refreshGalleryAdapter(); renderCurrentPage(true); scheduleAutoSave(); toast("Page duplicated")
    }

    private fun deletePage(index: Int) {
        if (pageSlots.size <= 1) { toast("At least 1 page is required"); return }
        if (index !in pageSlots.indices) return
        pageSlots.removeAt(index); val shifted = mutableMapOf<Int, MutableList<DrawItem>>()
        for ((k, v) in pageDrawings) if (k < index) shifted[k] = v else if (k > index) shifted[k - 1] = v
        pageDrawings.clear(); pageDrawings.putAll(shifted)
        if (index < currentPageIndex) currentPageIndex -= 1
        currentPageIndex = currentPageIndex.coerceIn(0, pageSlots.lastIndex)
        refreshGalleryAdapter(true); renderCurrentPage(true); scheduleAutoSave(); toast("Page deleted")
    }

    private fun goToPage(index: Int) {
        if (pageSlots.isEmpty()) return
        val clamped = index.coerceIn(0, pageSlots.size - 1); if (clamped == currentPageIndex) return
        currentPageIndex = clamped; galleryAdapter?.updateCurrent(currentPageIndex); renderCurrentPage(true); scheduleAutoSave()
    }

    private fun renderCurrentPage(resetZoom: Boolean) {
        if (pageSlots.isEmpty()) return
        val slot = pageSlots[currentPageIndex]
        val list = pageDrawings.getOrPut(currentPageIndex) { mutableListOf() }
        val w = max(1, boardCanvas.width); val h = max(1, boardCanvas.height)
        if (slot.docId == null || slot.sourcePageIndex == null) {
            currentPageBitmap = null
            boardCanvas.setPageData(null, slot.bgColor, list, resetZoom)
            return
        }
        val expectedPage = currentPageIndex
        scope.launch {
            try {
                val bmp = pdfManager.renderPageExact(slot.docId, slot.sourcePageIndex, w, h)
                if (expectedPage != currentPageIndex) {
                    bmp?.recycle()
                    return@launch
                }
                currentPageBitmap = bmp
                boardCanvas.setPageData(bmp, Color.WHITE, list, resetZoom)
            } catch (e: Throwable) {
                toast("Page render error: ${e.message}")
            }
        }
    }

    private fun exportPdf(uri: Uri) {
        if (pageSlots.isEmpty()) return
        exportProgressCard.visibility = View.VISIBLE
        popoverBackdrop.visibility = View.VISIBLE
        exportProgressBar.progress = 0
        txtExportStatus.text = "Preparing ${pageSlots.size} high-quality pages..."
        txtExportEta.text = "Estimated time: calculating..."
        scope.launch {
            try {
                pdfManager.exportAnnotatedPdf(uri, pageSlots, pageDrawings, max(1, boardCanvas.width), max(1, boardCanvas.height)) { done, total, etaSec ->
                    runOnUiThread {
                        val pct = ((done * 100f) / max(1, total)).roundToInt()
                        exportProgressBar.progress = pct
                        txtExportStatus.text = "Exporting Page $done of $total ($pct%)"
                        txtExportEta.text = if (done >= total) "Finalizing PDF file..." else "Estimated time left: ~${etaSec}s"
                    }
                }
                exportProgressCard.visibility = View.GONE
                popoverBackdrop.visibility = View.GONE
                toast("High-quality PDF exported successfully!")
            } catch (e: Exception) {
                exportProgressCard.visibility = View.GONE
                popoverBackdrop.visibility = View.GONE
                toast("Export failed: ${e.message}")
            }
        }
    }

    private fun insertBlankPage() {
        if (pageSlots.isEmpty()) { startBlankBoard(); return }
        val insertAt = currentPageIndex + 1; pageSlots.add(insertAt, PageSlot(null, null, Color.parseColor("#111827")))
        val shifted = mutableMapOf<Int, MutableList<DrawItem>>()
        for ((k, v) in pageDrawings) shifted[if (k >= insertAt) k + 1 else k] = v
        pageDrawings.clear(); pageDrawings.putAll(shifted); currentPageIndex = insertAt
        refreshGalleryAdapter(); renderCurrentPage(true); scheduleAutoSave(); toast("Blank page inserted")
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makePanelDraggable(panel: View, handle: View) {
        var dX = 0f; var dY = 0f
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dX = panel.x - event.rawX; dY = panel.y - event.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    panel.x = (event.rawX + dX).coerceIn(0f, max(0f, (panel.parent as View).width - panel.width.toFloat()))
                    panel.y = (event.rawY + dY).coerceIn(0f, max(0f, (panel.parent as View).height - panel.height.toFloat()))
                    true
                }
                else -> false
            }
        }
    }

    private fun setupDraggablePolls() {
        makePanelDraggable(pollCreatePanel, findViewById(R.id.pollCreateHandle))
        makePanelDraggable(pollResultPanel, findViewById(R.id.pollResultHandle))
        val timers = listOf(10, 30, 45, 60, 90, 120)
        val timerRow = findViewById<LinearLayout>(R.id.pollTimerRow); val timerButtons = mutableListOf<TextView>()
        for (sec in timers) {
            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                gravity = Gravity.CENTER; text = "${sec}s"; textSize = 11f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setOnClickListener {
                    selectedPollSeconds = sec
                    timerButtons.forEachIndexed { idx, b ->
                        val active = timers[idx] == sec
                        b.setBackgroundResource(if (active) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
                        b.setTextColor(Color.parseColor(if (active) "#2563EB" else "#34445A"))
                    }
                }
            }
            timerButtons.add(tv); timerRow.addView(tv)
        }
        timerButtons[1].performClick()

        val optRow = findViewById<LinearLayout>(R.id.pollOptionRow); val optButtons = mutableListOf<TextView>()
        for (cnt in 2..5) {
            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
                gravity = Gravity.CENTER; text = "$cnt Opt"; textSize = 11f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setOnClickListener {
                    selectedPollOptions = cnt
                    optButtons.forEachIndexed { idx, b ->
                        val active = (idx + 2) == cnt
                        b.setBackgroundResource(if (active) R.drawable.bg_dock_btn_active else R.drawable.bg_dock_btn)
                        b.setTextColor(Color.parseColor(if (active) "#2563EB" else "#34445A"))
                    }
                }
            }
            optButtons.add(tv); optRow.addView(tv)
        }
        optButtons[2].performClick()

        btnPoll.setOnClickListener {
            closeAllPopovers()
            if (activePollEndsAtMs > System.currentTimeMillis()) { toast("A poll is already running. Wait for timer to end."); pollResultPanel.visibility = View.VISIBLE; return@setOnClickListener }
            pollCreateError.visibility = View.GONE; pollCreatePanel.visibility = View.VISIBLE
        }
        findViewById<View>(R.id.btnClosePollCreate).setOnClickListener { pollCreatePanel.visibility = View.GONE }
        findViewById<View>(R.id.btnClosePollResult).setOnClickListener { pollResultPanel.visibility = View.GONE }
        btnPollAnalysis.setOnClickListener { closeAllPopovers(); pollResultPanel.visibility = View.VISIBLE; refreshPollResults() }
        findViewById<View>(R.id.btnLaunchPollNow).setOnClickListener {
            scope.launch {
                pollApi.createPoll(selectedPollSeconds, selectedPollOptions).onSuccess { poll ->
                    activePollEndsAtMs = poll.endsAtMs; pollCreatePanel.visibility = View.GONE
                    btnPollAnalysis.visibility = View.VISIBLE; pollResultPanel.visibility = View.VISIBLE
                    renderPollResult(poll); startPollCountdownLoop(); toast("Poll started!")
                }.onFailure { err -> pollCreateError.text = err.message ?: "Error creating poll"; pollCreateError.visibility = View.VISIBLE }
            }
        }
    }

    private fun startPollCountdownLoop() {
        pollTimerJob?.cancel()
        pollTimerJob = scope.launch {
            while (isActive) {
                val remMs = activePollEndsAtMs - System.currentTimeMillis()
                if (remMs > 0) {
                    val sec = ((remMs + 999) / 1000).toInt()
                    pollCountdownText.visibility = View.VISIBLE
                    pollCountdownText.text = String.format("%02d:%02d", sec / 60, sec % 60)
                    delay(500)
                } else { pollCountdownText.visibility = View.GONE; refreshPollResults(); break }
            }
        }
    }

    private fun refreshPollResults() {
        scope.launch { pollApi.fetchResults().onSuccess { poll -> if (poll != null) { btnPollAnalysis.visibility = View.VISIBLE; renderPollResult(poll) } } }
    }

    private fun renderPollResult(poll: PollResultState) {
        pollResultTitle.text = "⋮⋮ ${poll.title}"
        val running = poll.status == "active" && poll.endsAtMs > System.currentTimeMillis()
        pollBarsContainer.removeAllViews()
        if (running) { pollResultMeta.text = "Responses are being collected. Results appear when timer ends."; return }
        pollResultMeta.text = "${poll.total} vote(s) received · Poll ended"
        val maxVotes = max(1, poll.options.maxOfOrNull { it.count } ?: 1)
        for (opt in poll.options) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
            val label = TextView(this).apply { text = "${opt.key} · ${opt.label}: ${opt.count}"; textSize = 12f; setTextColor(Color.parseColor("#34445A")); setTypeface(typeface, android.graphics.Typeface.BOLD) }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = maxVotes; progress = opt.count }
            row.addView(label); row.addView(bar); pollBarsContainer.addView(row)
        }
    }

    private fun toast(msg: String) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        super.onDestroy(); stopBoardTimerLoop(); scope.cancel()
        galleryAdapter?.clearCache(); ShapeRenderer.clearImageCache()
        currentPageBitmap?.recycle(); pdfManager.close()
    }
}
