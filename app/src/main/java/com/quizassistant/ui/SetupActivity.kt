package com.quizassistant.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.quizassistant.R
import com.quizassistant.capture.accessibility.AccessibilityCaptureBus
import com.quizassistant.capture.network.NetworkCaptureBus
import com.quizassistant.core.model.LlmTier
import com.quizassistant.engine.AssistantForegroundService
import com.quizassistant.llm.ApiProtocol
import com.quizassistant.llm.LlmConfigStore
import com.quizassistant.llm.LlmModelProfile

/**
 * Minimal setup, permission, and Dual-LLM configuration dashboard.
 * All runtime capture, LLM streaming, and HUD rendering happen in background services.
 */
class SetupActivity : AppCompatActivity() {

    private lateinit var tvOverlayPermStatus: TextView
    private lateinit var tvNotifPermStatus: TextView
    private lateinit var tvVpnStatus: TextView
    private lateinit var tvA11yStatus: TextView
    private lateinit var tvOcrStatus: TextView
    private lateinit var tvServiceStatus: TextView
    private lateinit var btnToggleTouchLock: Button
    private lateinit var cbManualTriggerMode: CheckBox
    private lateinit var etTargetPackage: EditText

    // Phase 5: Dual-LLM config fields
    private lateinit var configStore: LlmConfigStore
    private lateinit var etFastEndpoint: EditText
    private lateinit var etFastModel: EditText
    private lateinit var etFastApiKey: EditText
    private lateinit var cbFastSendImage: CheckBox
    private lateinit var cbAccurateEnabled: CheckBox
    private lateinit var etAccEndpoint: EditText
    private lateinit var etAccModel: EditText
    private lateinit var etAccApiKey: EditText
    private lateinit var cbAccSendImage: CheckBox
    private lateinit var cbGroq70Enabled: CheckBox
    private lateinit var etGroq70ApiKey: EditText
    private lateinit var cbH2TextEnabled: CheckBox
    private lateinit var cbH2VisionLowEnabled: CheckBox
    private lateinit var cbH2VisionEnabled: CheckBox
    private lateinit var etH2Model: EditText
    private lateinit var etH2ApiKey: EditText
    private lateinit var cbH2HighHudEnabled: CheckBox
    private lateinit var cbNeonHudEnabled: CheckBox
    private lateinit var etNeonModel: EditText
    private lateinit var etNeonApiKey: EditText

    private var fastProtocol: ApiProtocol = ApiProtocol.OPENAI_COMPATIBLE
    private var fastLabel: String = "Groq-8B"
    private var accProtocol: ApiProtocol = ApiProtocol.GEMINI_NATIVE
    private var accLabel: String = "Gemini-Flash"

    private val requestNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshStatus()
        }

    private val requestVpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                startPlanAVpn()
            } else {
                Toast.makeText(this, "VPN izni reddedildi.", Toast.LENGTH_SHORT).show()
            }
            refreshStatus()
        }

    private val requestMediaProjection =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                AssistantForegroundService.sendMediaProjectionToken(this, result.resultCode, data)
                tvOcrStatus.postDelayed({ refreshStatus() }, 300)
            } else {
                Toast.makeText(this, "Ekran yakalama (OCR) izni reddedildi.", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        configStore = LlmConfigStore(applicationContext)

        tvOverlayPermStatus = findViewById(R.id.tvOverlayPermStatus)
        tvNotifPermStatus = findViewById(R.id.tvNotifPermStatus)
        tvVpnStatus = findViewById(R.id.tvVpnStatus)
        tvA11yStatus = findViewById(R.id.tvA11yStatus)
        tvOcrStatus = findViewById(R.id.tvOcrStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        btnToggleTouchLock = findViewById(R.id.btnToggleTouchLock)
        cbManualTriggerMode = findViewById(R.id.cbManualTriggerMode)
        etTargetPackage = findViewById(R.id.etTargetPackage)

        cbManualTriggerMode.isChecked = configStore.isManualTriggerMode()
        cbManualTriggerMode.setOnCheckedChangeListener { _, isChecked ->
            configStore.setManualTriggerMode(isChecked)
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_SYNC_MANUAL_MODE)
        }

        etFastEndpoint = findViewById(R.id.etFastEndpoint)
        etFastModel = findViewById(R.id.etFastModel)
        etFastApiKey = findViewById(R.id.etFastApiKey)
        cbFastSendImage = findViewById(R.id.cbFastSendImage)
        cbAccurateEnabled = findViewById(R.id.cbAccurateEnabled)
        etAccEndpoint = findViewById(R.id.etAccEndpoint)
        etAccModel = findViewById(R.id.etAccModel)
        etAccApiKey = findViewById(R.id.etAccApiKey)
        cbAccSendImage = findViewById(R.id.cbAccSendImage)
        cbGroq70Enabled = findViewById(R.id.cbGroq70Enabled)
        etGroq70ApiKey = findViewById(R.id.etGroq70ApiKey)
        cbH2TextEnabled = findViewById(R.id.cbH2TextEnabled)
        cbH2VisionLowEnabled = findViewById(R.id.cbH2VisionLowEnabled)
        cbH2VisionEnabled = findViewById(R.id.cbH2VisionEnabled)
        etH2Model = findViewById(R.id.etH2Model)
        etH2ApiKey = findViewById(R.id.etH2ApiKey)
        cbH2HighHudEnabled = findViewById(R.id.cbH2HighHudEnabled)
        cbNeonHudEnabled = findViewById(R.id.cbNeonHudEnabled)
        etNeonModel = findViewById(R.id.etNeonModel)
        etNeonApiKey = findViewById(R.id.etNeonApiKey)

        cbH2HighHudEnabled.setOnCheckedChangeListener { _, _ ->
            saveLlmProfiles()
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_SYNC_MANUAL_MODE)
        }
        cbNeonHudEnabled.setOnCheckedChangeListener { _, _ ->
            saveLlmProfiles()
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_SYNC_MANUAL_MODE)
        }

        loadLlmFieldsFromStore()
        setupPermissionButtons()
        setupPlanAControls()
        setupLlmControls()
    }

    private fun loadLlmFieldsFromStore() {
        val fast = configStore.loadFastProfile()
        fastProtocol = fast.protocol
        fastLabel = fast.label
        etFastEndpoint.setText(fast.endpointUrl)
        etFastModel.setText(fast.modelName)
        etFastApiKey.setText(fast.apiKey)
        cbFastSendImage.isChecked = fast.sendImage

        val acc = configStore.loadAccurateProfile()
        accProtocol = acc.protocol
        accLabel = acc.label
        cbAccurateEnabled.isChecked = acc.enabled
        etAccEndpoint.setText(acc.endpointUrl)
        etAccModel.setText(acc.modelName)
        etAccApiKey.setText(acc.apiKey)
        cbAccSendImage.isChecked = acc.sendImage

        val groq70 = configStore.loadGroq70bProfile()
        cbGroq70Enabled.isChecked = groq70.enabled
        etGroq70ApiKey.setText(groq70.apiKey)

        val h2Text = configStore.loadHydrogenTextProfile()
        val h2VisionLow = configStore.loadHydrogenVisionLowProfile()
        val h2Vision = configStore.loadHydrogenVisionProfile()
        cbH2TextEnabled.isChecked = h2Text.enabled
        cbH2VisionLowEnabled.isChecked = h2VisionLow.enabled
        cbH2VisionEnabled.isChecked = h2Vision.enabled
        etH2Model.setText(h2Text.modelName.ifBlank { "gemini-4-hydrogen" })
        etH2ApiKey.setText(h2Text.apiKey)

        val h2High = configStore.loadHydrogenHighProfile()
        cbH2HighHudEnabled.isChecked = h2High.enabled

        val neon = configStore.loadNeonProfile()
        cbNeonHudEnabled.isChecked = neon.enabled
        etNeonModel.setText(neon.modelName.ifBlank { "gemini-4-neon" })
        etNeonApiKey.setText(neon.apiKey)
    }

    private fun setupPermissionButtons() {
        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnGrantNotifications).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                Toast.makeText(this, "Android 13 altı için bildirim izni otomatik aktif.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnOpenA11ySettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnGrantMediaProjection).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            requestMediaProjection.launch(pm.createScreenCaptureIntent())
        }

        findViewById<Button>(R.id.btnTestPlanCOcr).setOnClickListener {
            if (!AssistantForegroundService.isOcrProjectionReady) {
                Toast.makeText(this, "Önce 4. Plan C ekran yakalama iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_PLAN_C_OCR)
        }

        findViewById<Button>(R.id.btnStartOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveLlmProfiles()
            val targetPkg = etTargetPackage.text?.toString()?.trim().orEmpty()
            AssistantForegroundService.sendAction(
                this,
                AssistantForegroundService.ACTION_START,
                targetPackage = targetPkg
            )
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }

        findViewById<Button>(R.id.btnStopOverlay).setOnClickListener {
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_STOP)
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }

        btnToggleTouchLock.setOnClickListener {
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TOGGLE_TOUCH_LOCK)
            tvServiceStatus.postDelayed({ refreshStatus() }, 150)
        }

        findViewById<Button>(R.id.btnTestLatency).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_DUAL_HUD)
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }
    }

    private fun setupPlanAControls() {
        findViewById<Button>(R.id.btnStartVpn).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                requestVpnPermission.launch(prepareIntent)
            } else {
                startPlanAVpn()
            }
        }

        findViewById<Button>(R.id.btnStopVpn).setOnClickListener {
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_STOP_VPN_MONITOR)
            tvVpnStatus.postDelayed({ refreshStatus() }, 200)
        }

        findViewById<Button>(R.id.btnTestPlanAJson).setOnClickListener {
            if (!NetworkCaptureBus.isVpnActive) {
                Toast.makeText(this, "Önce Plan A VPN'i başlatın.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_PLAN_A_JSON)
        }

        findViewById<Button>(R.id.btnTestPlanAOpen).setOnClickListener {
            if (!NetworkCaptureBus.isVpnActive) {
                Toast.makeText(this, "Önce Plan A VPN'i başlatın.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_PLAN_A_OPEN_ENDED)
        }

        findViewById<Button>(R.id.btnTestPlanATls).setOnClickListener {
            if (!NetworkCaptureBus.isVpnActive) {
                Toast.makeText(this, "Önce Plan A VPN'i başlatın.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_PLAN_A_TLS)
            tvVpnStatus.postDelayed({ refreshStatus() }, 300)
        }
    }

    private fun setupLlmControls() {
        findViewById<Button>(R.id.btnFastPresetGroq).setOnClickListener {
            val p = LlmModelProfile.groqFastPreset(etFastApiKey.text.toString())
            applyFastPreset(p)
        }
        findViewById<Button>(R.id.btnFastPresetGemini).setOnClickListener {
            val p = LlmModelProfile.geminiFastPreset(etFastApiKey.text.toString())
            applyFastPreset(p)
        }
        findViewById<Button>(R.id.btnAccPresetGemini).setOnClickListener {
            val p = LlmModelProfile.geminiAccuratePreset(etAccApiKey.text.toString())
            applyAccPreset(p)
        }
        findViewById<Button>(R.id.btnAccPresetGroq70).setOnClickListener {
            val p = LlmModelProfile.groqAccuratePreset(etAccApiKey.text.toString())
            applyAccPreset(p)
        }
        findViewById<Button>(R.id.btnAccPresetOpenAi).setOnClickListener {
            val p = LlmModelProfile.openAiAccuratePreset(etAccApiKey.text.toString())
            applyAccPreset(p)
        }

        findViewById<Button>(R.id.btnSaveAndWarmLlm).setOnClickListener {
            saveLlmProfiles()
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_WARM_LLM)
            Toast.makeText(this, "LLM profilleri kaydedildi & TLS bağlantısı ısıtıldı.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnTestLiveLlmMcq).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveLlmProfiles()
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_LIVE_LLM, openEnded = false)
        }

        findViewById<Button>(R.id.btnTestLiveLlmOpen).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveLlmProfiles()
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_LIVE_LLM, openEnded = true)
        }
    }

    private fun applyFastPreset(p: LlmModelProfile) {
        fastProtocol = p.protocol
        fastLabel = p.label
        etFastEndpoint.setText(p.endpointUrl)
        etFastModel.setText(p.modelName)
    }

    private fun applyAccPreset(p: LlmModelProfile) {
        accProtocol = p.protocol
        accLabel = p.label
        cbAccurateEnabled.isChecked = true
        etAccEndpoint.setText(p.endpointUrl)
        etAccModel.setText(p.modelName)
    }

    private fun saveLlmProfiles() {
        val fastUrl = etFastEndpoint.text.toString().trim()
        val inferredFastProto = if (fastUrl.contains("generativelanguage.googleapis.com")) {
            ApiProtocol.GEMINI_NATIVE
        } else {
            ApiProtocol.OPENAI_COMPATIBLE
        }

        configStore.saveProfile(
            LlmModelProfile(
                tier = LlmTier.FAST,
                enabled = true,
                label = fastLabel,
                protocol = inferredFastProto,
                endpointUrl = fastUrl,
                modelName = etFastModel.text.toString().trim(),
                apiKey = etFastApiKey.text.toString().trim(),
                sendImage = cbFastSendImage.isChecked
            )
        )

        val accUrl = etAccEndpoint.text.toString().trim()
        val inferredAccProto = if (accUrl.contains("generativelanguage.googleapis.com")) {
            ApiProtocol.GEMINI_NATIVE
        } else {
            ApiProtocol.OPENAI_COMPATIBLE
        }

        configStore.saveProfile(
            LlmModelProfile(
                tier = LlmTier.ACCURATE,
                enabled = cbAccurateEnabled.isChecked,
                label = accLabel,
                protocol = inferredAccProto,
                endpointUrl = accUrl,
                modelName = etAccModel.text.toString().trim(),
                apiKey = etAccApiKey.text.toString().trim(),
                sendImage = cbAccSendImage.isChecked
            )
        )

        configStore.saveProfile(
            LlmModelProfile.groq70bSlotPreset(etGroq70ApiKey.text.toString().trim()).copy(
                enabled = cbGroq70Enabled.isChecked
            )
        )

        val h2Model = etH2Model.text.toString().trim().ifBlank { "gemini-4-hydrogen" }
        val h2Key = etH2ApiKey.text.toString().trim()
        configStore.saveProfile(
            LlmModelProfile.hydrogenTextPreset(h2Key).copy(
                enabled = cbH2TextEnabled.isChecked,
                modelName = h2Model
            )
        )
        configStore.saveProfile(
            LlmModelProfile.hydrogenVisionLowPreset(h2Key).copy(
                enabled = cbH2VisionLowEnabled.isChecked,
                modelName = h2Model
            )
        )
        configStore.saveProfile(
            LlmModelProfile.hydrogenVisionPreset(h2Key).copy(
                enabled = cbH2VisionEnabled.isChecked,
                modelName = h2Model
            )
        )

        configStore.saveProfile(
            LlmModelProfile.hydrogenHighPreset(h2Key).copy(
                enabled = cbH2HighHudEnabled.isChecked,
                modelName = h2Model
            )
        )

        val neonModel = etNeonModel.text.toString().trim().ifBlank { "gemini-4-neon" }
        val neonKey = etNeonApiKey.text.toString().trim()
        configStore.saveProfile(
            LlmModelProfile.geminiNeonPreset(neonKey).copy(
                enabled = cbNeonHudEnabled.isChecked,
                modelName = neonModel
            )
        )
    }

    private fun startPlanAVpn() {
        saveLlmProfiles()
        val targetPkg = etTargetPackage.text?.toString()?.trim().orEmpty()
        AssistantForegroundService.sendAction(
            this,
            AssistantForegroundService.ACTION_START_VPN_MONITOR,
            targetPackage = targetPkg
        )
        tvVpnStatus.postDelayed({ refreshStatus() }, 350)
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        refreshStatus()
    }

    override fun onPause() {
        isForeground = false
        super.onPause()
    }

    companion object {
        @Volatile
        var isForeground: Boolean = false
            private set
    }

    private fun refreshStatus() {
        val overlayGranted = Settings.canDrawOverlays(this)
        tvOverlayPermStatus.text = if (overlayGranted) {
            "Overlay İzni: ✅ VERİLDİ"
        } else {
            "Overlay İzni: ❌ EKSİK"
        }

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        tvNotifPermStatus.text = if (notifGranted) {
            "Bildirim İzni (Android 13): ✅ VERİLDİ"
        } else {
            "Bildirim İzni (Android 13): ⚠️ EKSİK"
        }

        tvVpnStatus.text = if (NetworkCaptureBus.isVpnActive) {
            "Plan A (VPN): 🟢 AKTİF (${NetworkCaptureBus.targetPackageName.ifBlank { "Self-Test" }})"
        } else {
            "Plan A (VPN): ⚪ KAPALI"
        }

        tvA11yStatus.text = if (AccessibilityCaptureBus.isServiceConnected) {
            "Plan B (Accessibility): 🟢 BAĞLI (Salt-Okunur)"
        } else {
            "Plan B (Accessibility): ❌ KAPALI"
        }

        tvOcrStatus.text = if (AssistantForegroundService.isOcrProjectionReady) {
            "Plan C (OCR / Ekran Yakalama): 🟢 HAZIR"
        } else {
            "Plan C (OCR / Ekran Yakalama): ⚪ KAPALI"
        }

        tvServiceStatus.text = if (AssistantForegroundService.isRunning) {
            "HUD Durumu: 🟢 AKTİF"
        } else {
            "HUD Durumu: ⚪ KAPALI"
        }

        btnToggleTouchLock.text = if (AssistantForegroundService.isTouchLocked) {
            "HUD Dokunma Kilidi: 🔒 KİLİTLİ (Dokunma Oyuna Geçer)"
        } else {
            "HUD Dokunma Kilidi: 🔓 AÇIK (Sürüklenebilir)"
        }
    }
}
