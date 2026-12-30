package com.screenshield.privacy.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.screenshield.privacy.R
import com.screenshield.privacy.data.PrivacyPreferences
import com.screenshield.privacy.databinding.ActivityAppPickerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppPickerBinding
    private lateinit var prefs: PrivacyPreferences
    private lateinit var adapter: AppPickerAdapter

    private val allApps = mutableListOf<AppEntry>()
    private val selectedPackages = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrivacyPreferences(this)
        selectedPackages.addAll(prefs.sensitiveApps)
        updateSelectedCount()

        binding.btnBack.setOnClickListener { finish() }

        adapter = AppPickerAdapter { entry, checked ->
            if (checked) {
                selectedPackages.add(entry.packageName)
            } else {
                selectedPackages.remove(entry.packageName)
            }
            prefs.sensitiveApps = selectedPackages
            updateSelectedCount()
        }

        binding.rvApps.layoutManager = LinearLayoutManager(this)
        binding.rvApps.adapter = adapter

        binding.etSearchApps.doAfterTextChanged { text ->
            filterApps(text?.toString().orEmpty())
        }

        loadInstalledApps()
    }

    private fun loadInstalledApps() {
        binding.progressLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolved = pm.queryIntentActivities(launcherIntent, 0)
                resolved
                    .asSequence()
                    .map { it.activityInfo.packageName }
                    .distinct()
                    .filter { it != packageName }
                    .mapNotNull { pkg ->
                        try {
                            val appInfo = pm.getApplicationInfo(pkg, 0)
                            val label = pm.getApplicationLabel(appInfo).toString()
                            val icon = pm.getApplicationIcon(appInfo)
                            AppEntry(
                                packageName = pkg,
                                label = label,
                                icon = icon,
                                isSelected = selectedPackages.contains(pkg)
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                    .sortedWith(compareByDescending<AppEntry> { it.isSelected }.thenBy { it.label.lowercase() })
                    .toList()
            }

            allApps.clear()
            allApps.addAll(loaded)
            binding.progressLoading.visibility = View.GONE
            filterApps(binding.etSearchApps.text?.toString().orEmpty())
        }
    }

    private fun filterApps(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submitList(filtered)
        binding.tvEmptyApps.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSelectedCount() {
        binding.tvSelectedCount.text = getString(R.string.selected_apps_count, selectedPackages.size)
    }
}
