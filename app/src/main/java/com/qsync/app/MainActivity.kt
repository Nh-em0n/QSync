package com.qsync.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.qsync.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var adapter: FileAdapter
    private var allItems: List<LocalFileItem> = emptyList()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Scan regardless of partial grant; scanner handles missing permissions gracefully.
        scanFiles()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)

        if (!prefs.isLoggedIn()) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        if (!prefs.hasRepo()) {
            startActivity(Intent(this, RepoActivity::class.java))
            finish()
            return
        }

        adapter = FileAdapter(onSelectionChanged = { updateCounts() })
        binding.recyclerFiles.layoutManager = LinearLayoutManager(this)
        binding.recyclerFiles.adapter = adapter

        binding.textRepo.text = "Repo: ${prefs.repoOwner}/${prefs.repoName} (${prefs.branch})"

        binding.btnScan.setOnClickListener { ensurePermissionsAndScan() }
        binding.btnSync.setOnClickListener { syncSelected() }
        binding.btnChangeRepo.setOnClickListener {
            startActivity(Intent(this, RepoActivity::class.java))
        }
        binding.btnLogout.setOnClickListener {
            prefs.clearAuth()
            prefs.clearRepo()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
        binding.checkSelectAll.setOnCheckedChangeListener { _, isChecked ->
            adapter.setAllSelected(isChecked)
        }

        observeWork()
        ensurePermissionsAndScan()
    }

    override fun onResume() {
        super.onResume()
        if (prefs.hasRepo()) {
            binding.textRepo.text = "Repo: ${prefs.repoOwner}/${prefs.repoName} (${prefs.branch})"
        }
    }

    private fun ensurePermissionsAndScan() {
        val needed = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            scanFiles()
        }
    }

    private fun requiredPermissions(): List<String> {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.READ_MEDIA_IMAGES
            perms += Manifest.permission.READ_MEDIA_VIDEO
            perms += Manifest.permission.READ_MEDIA_AUDIO
            perms += Manifest.permission.POST_NOTIFICATIONS
        } else {
            perms += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        // On Android 14+ the user may grant partial access; we request visual user selected too.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            perms += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        return perms
    }

    private fun scanFiles() {
        binding.progress.visibility = View.VISIBLE
        binding.textStatus.text = "Scanning device files..."
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                FileScanner(this@MainActivity).scan()
            }
            allItems = items
            val synced = prefs.getSyncedMap().keys
            adapter.submit(items, synced)
            binding.progress.visibility = View.GONE
            binding.textEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            binding.textStatus.text = if (items.isEmpty()) {
                "No files found. Check permissions or add files to the device."
            } else {
                "Found ${items.size} files. Default selection excludes video, audio, and files > 10 MB."
            }
            updateCounts()
        }
    }

    private fun updateCounts() {
        val total = adapter.getItems().size
        val selected = adapter.selectedItems().size
        val synced = prefs.getSyncedMap().size
        binding.textCounts.text = "$selected selected / $total found / $synced synced"
    }

    private fun syncSelected() {
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) {
            Toast.makeText(this, "No new files selected to sync.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!prefs.isLoggedIn() || !prefs.hasRepo()) {
            Toast.makeText(this, "Login and repo required.", Toast.LENGTH_SHORT).show()
            return
        }

        val keys = selected.map { it.localKey }.toTypedArray()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf(SyncWorker.KEY_FILES to keys))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag(SyncWorker.WORK_NAME)
            .build()

        WorkManager.getInstance(this).enqueueUniqueWork(
            SyncWorker.WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
        binding.textStatus.text = "Sync queued for ${selected.size} file(s)..."
        Toast.makeText(this, "Sync started (${selected.size} files).", Toast.LENGTH_SHORT).show()
    }

    private fun observeWork() {
        WorkManager.getInstance(this)
            .getWorkInfosForUniqueWorkLiveData(SyncWorker.WORK_NAME)
            .observe(this) { infos ->
                val info = infos?.lastOrNull() ?: return@observe
                when (info.state) {
                    WorkInfo.State.RUNNING -> {
                        binding.progress.visibility = View.VISIBLE
                        binding.btnSync.isEnabled = false
                        binding.textStatus.text = "Syncing..."
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        binding.progress.visibility = View.GONE
                        binding.btnSync.isEnabled = true
                        val msg = info.outputData.getString("message") ?: "Sync complete."
                        binding.textStatus.text = msg
                        // Refresh list to mark synced items
                        val synced = prefs.getSyncedMap().keys
                        adapter.submit(allItems, synced)
                        updateCounts()
                    }
                    WorkInfo.State.FAILED -> {
                        binding.progress.visibility = View.GONE
                        binding.btnSync.isEnabled = true
                        val msg = info.outputData.getString("message")
                            ?: info.outputData.getString("error")
                            ?: "Sync failed."
                        val errors = info.outputData.getString("errors")
                        binding.textStatus.text = if (!errors.isNullOrBlank()) "$msg\n$errors" else msg
                        val synced = prefs.getSyncedMap().keys
                        adapter.submit(allItems, synced)
                        updateCounts()
                    }
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        binding.progress.visibility = View.VISIBLE
                        binding.btnSync.isEnabled = false
                        binding.textStatus.text = "Waiting for network..."
                    }
                    WorkInfo.State.CANCELLED -> {
                        binding.progress.visibility = View.GONE
                        binding.btnSync.isEnabled = true
                        binding.textStatus.text = "Sync cancelled."
                    }
                }
            }
    }
}
