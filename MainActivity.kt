package com.touchboundary.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.touchboundary.app.databinding.ActivityMainBinding
import com.touchboundary.app.model.ProfileStore
import com.touchboundary.app.model.TouchProfile
import com.touchboundary.app.service.TouchLockService

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: ProfileStore
    private lateinit var profiles: MutableList<TouchProfile>
    private lateinit var selectedId: String
    private var suppressSwitchEvents = false
    private val handler = Handler(Looper.getMainLooper())

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional for foreground service notification */ }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionBanner()
        // Android 12+ AppOps can take ~300ms to reflect the toggle after returning
        handler.postDelayed({
            updatePermissionBanner()
            if (TouchLockService.canDrawOverlaysCompat(this)) {
                Toast.makeText(
                    this,
                    "Permission granted! Tap Activate Touch Lock.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }, 450L)
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val err = intent?.getStringExtra(TouchLockService.EXTRA_ERROR)
            if (!err.isNullOrBlank()) {
                binding.tvServiceStatus.text = err
            }
            updateLockButtonUI()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = ProfileStore(this)
        profiles = store.loadProfiles()
        selectedId = store.loadSelectedId(profiles)

        requestNotificationPermissionIfNeeded()
        setupListeners()
        renderProfiles()
        bindActiveProfile()
        updatePermissionBanner()
        updateLockButtonUI()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(TouchLockService.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
        updateLockButtonUI()
        handler.postDelayed({
            updatePermissionBanner()
            updateLockButtonUI()
        }, 400L)
    }

    private fun activeProfile(): TouchProfile =
        profiles.firstOrNull { it.id == selectedId } ?: profiles.first()

    private fun updateActive(transform: (TouchProfile) -> TouchProfile) {
        val idx = profiles.indexOfFirst { it.id == selectedId }
        if (idx < 0) return
        val updated = transform(profiles[idx]).clamped()
        profiles[idx] = updated
        store.saveProfiles(profiles)
        bindActiveProfile(pushToService = TouchLockService.isRunning)
    }

    private fun openOverlayPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlaySettingsLauncher.launch(intent)
        } catch (_: Exception) {
            try {
                overlaySettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (e: Exception) {
                Toast.makeText(this, "Open Settings → Apps → TouchBoundary → Display over other apps", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openAppInfoSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun setupListeners() {
        binding.btnGrantPermission.setOnClickListener {
            openOverlayPermissionSettings()
        }

        binding.btnOpenAppInfo.setOnClickListener {
            openAppInfoSettings()
        }

        binding.btnOrientation.setOnClickListener {
            updateActive { it.copy(isLandscape = !it.isLandscape) }
        }

        binding.zoneEditorView.onZoneChanged = { l, t, r, b ->
            updateActive { it.copy(left = l, top = t, right = r, bottom = b) }
        }

        binding.btnToggleLock.setOnClickListener {
            if (TouchLockService.isRunning) {
                TouchLockService.stop(this)
                Toast.makeText(this, "Touch lock stopped.", Toast.LENGTH_SHORT).show()
                updateLockButtonUI()
                return@setOnClickListener
            }

            if (!TouchLockService.canDrawOverlaysCompat(this)) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Overlay permission not detected")
                    .setMessage(
                        "Android is still reporting Display over other apps as off. If you already enabled it, tap Try Starting Anyway. On Android 13+, open App Info → ⋮ menu → Allow restricted settings."
                    )
                    .setPositiveButton("Try Starting Anyway") { _, _ ->
                        TouchLockService.startOrUpdate(this, activeProfile())
                        handler.postDelayed({ updateLockButtonUI() }, 300L)
                    }
                    .setNeutralButton("Open Settings") { _, _ ->
                        openOverlayPermissionSettings()
                    }
                    .setNegativeButton("App Info") { _, _ ->
                        openAppInfoSettings()
                    }
                    .show()
                return@setOnClickListener
            }

            val ok = TouchLockService.startOrUpdate(this, activeProfile())
            if (ok) {
                Toast.makeText(
                    this,
                    "Lock active! Switch to BGMI or YouTube now.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            handler.postDelayed({ updateLockButtonUI() }, 300L)
        }

        binding.btnNewProfile.setOnClickListener { showCreateDialog() }
        binding.btnRenameProfile.setOnClickListener { showRenameDialog() }
        binding.btnDeleteProfile.setOnClickListener { deleteActiveProfile() }

        binding.switchBlockShade.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchEvents) updateActive { it.copy(blockNotificationShade = checked) }
        }
        binding.switchPalmGuard.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchEvents) updateActive { it.copy(edgePalmGuard = checked) }
        }
        binding.switchHaptics.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchEvents) updateActive { it.copy(hapticsEnabled = checked) }
        }
        binding.switchShowTint.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchEvents) updateActive { it.copy(showBlockedTint = checked) }
        }
    }

    private fun renderProfiles() {
        binding.chipGroupProfiles.removeAllViews()
        profiles.forEach { profile ->
            val chip = Chip(this).apply {
                text = profile.name
                isCheckable = true
                isChecked = profile.id == selectedId
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                chipBackgroundColor = ColorStateList.valueOf(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (profile.id == selectedId) R.color.accent_soft else R.color.surface_elevated
                    )
                )
                chipStrokeColor = ColorStateList.valueOf(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (profile.id == selectedId) R.color.accent else R.color.hairline
                    )
                )
                chipStrokeWidth = resources.displayMetrics.density
                setOnClickListener {
                    selectedId = profile.id
                    store.saveSelectedId(selectedId)
                    renderProfiles()
                    bindActiveProfile(pushToService = TouchLockService.isRunning)
                }
            }
            binding.chipGroupProfiles.addView(chip)
        }
        binding.btnDeleteProfile.isEnabled = profiles.size > 1
    }

    private fun bindActiveProfile(pushToService: Boolean = false) {
        val profile = activeProfile()
        binding.tvActiveProfile.text = profile.name
        binding.btnOrientation.text = if (profile.isLandscape) "Landscape" else "Portrait"
        val wPct = ((profile.right - profile.left) * 100).toInt()
        val hPct = ((profile.bottom - profile.top) * 100).toInt()
        binding.tvZoneReadout.text = "Drag edges or center handle · Size $wPct% × $hPct%"

        binding.zoneEditorView.isLandscape = profile.isLandscape
        binding.zoneEditorView.setZone(
            profile.left,
            profile.top,
            profile.right,
            profile.bottom,
            profile.edgePalmGuard
        )

        suppressSwitchEvents = true
        binding.switchBlockShade.isChecked = profile.blockNotificationShade
        binding.switchPalmGuard.isChecked = profile.edgePalmGuard
        binding.switchHaptics.isChecked = profile.hapticsEnabled
        binding.switchShowTint.isChecked = profile.showBlockedTint
        suppressSwitchEvents = false

        if (pushToService && TouchLockService.isRunning && TouchLockService.canDrawOverlaysCompat(this)) {
            TouchLockService.startOrUpdate(this, profile)
        }
    }

    private fun showCreateDialog() {
        val input = EditText(this).apply {
            hint = "Profile name (e.g. Call of Duty)"
            setSingleLine()
        }
        val wrap = LinearLayout(this).apply {
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("New profile")
            .setView(wrap)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val created = TouchProfile(
                        name = name,
                        isLandscape = activeProfile().isLandscape
                    )
                    profiles.add(created)
                    selectedId = created.id
                    store.saveProfiles(profiles)
                    store.saveSelectedId(selectedId)
                    renderProfiles()
                    bindActiveProfile()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameDialog() {
        val current = activeProfile()
        val input = EditText(this).apply {
            setText(current.name)
            setSingleLine()
        }
        val wrap = LinearLayout(this).apply {
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename profile")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val nextName = input.text.toString().trim()
                if (nextName.isNotEmpty()) {
                    updateActive { it.copy(name = nextName) }
                    renderProfiles()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteActiveProfile() {
        if (profiles.size <= 1) return
        profiles.removeAll { it.id == selectedId }
        selectedId = profiles.first().id
        store.saveProfiles(profiles)
        store.saveSelectedId(selectedId)
        renderProfiles()
        bindActiveProfile(pushToService = TouchLockService.isRunning)
    }

    private fun updatePermissionBanner() {
        val granted = TouchLockService.canDrawOverlaysCompat(this)
        binding.cardPermission.visibility = if (granted) View.GONE else View.VISIBLE
    }

    private fun updateLockButtonUI() {
        val running = TouchLockService.isRunning
        if (running) {
            binding.btnToggleLock.setText(R.string.stop_lock)
            binding.btnToggleLock.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.safe))
            binding.tvServiceStatus.text = "Lock active · Blocking touches outside zone"
        } else {
            binding.btnToggleLock.setText(R.string.start_lock)
            binding.btnToggleLock.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent))
            binding.tvServiceStatus.text = TouchLockService.lastError ?: getString(R.string.subtitle)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
