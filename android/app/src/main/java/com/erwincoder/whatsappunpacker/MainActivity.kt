package com.erwincoder.whatsappunpacker

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.erwincoder.whatsappunpacker.databinding.ActivityMainBinding
import com.erwincoder.whatsappunpacker.ui.LibraryFragment
import com.erwincoder.whatsappunpacker.ui.SettingsFragment
import com.erwincoder.whatsappunpacker.ui.UnpackFragment
import com.erwincoder.whatsappunpacker.util.SettingsManager

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsManager

    private lateinit var unpackFragment: UnpackFragment
    private lateinit var libraryFragment: LibraryFragment
    private lateinit var settingsFragment: SettingsFragment
    private lateinit var activeFragment: Fragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsManager(this)

        if (savedInstanceState == null) {
            unpackFragment = UnpackFragment()
            libraryFragment = LibraryFragment()
            settingsFragment = SettingsFragment()
            activeFragment = unpackFragment
            supportFragmentManager.beginTransaction()
                .add(R.id.fragment_container, settingsFragment, "settings").hide(settingsFragment)
                .add(R.id.fragment_container, libraryFragment, "library").hide(libraryFragment)
                .add(R.id.fragment_container, unpackFragment, "unpack")
                .commit()
        } else {
            unpackFragment = supportFragmentManager.findFragmentByTag("unpack") as? UnpackFragment ?: UnpackFragment()
            libraryFragment = supportFragmentManager.findFragmentByTag("library") as? LibraryFragment ?: LibraryFragment()
            settingsFragment = supportFragmentManager.findFragmentByTag("settings") as? SettingsFragment ?: SettingsFragment()
            activeFragment = listOf(unpackFragment, libraryFragment, settingsFragment).firstOrNull { !it.isHidden } ?: unpackFragment
        }

        refreshLibraryTabVisibility()

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_unpack -> {
                    switchFragment(unpackFragment)
                    true
                }
                R.id.nav_library -> {
                    switchFragment(libraryFragment)
                    libraryFragment.loadExports()
                    true
                }
                R.id.nav_settings -> {
                    switchFragment(settingsFragment)
                    true
                }
                else -> false
            }
        }

        handleShareOrViewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareOrViewIntent(intent)
    }

    private fun switchFragment(target: Fragment) {
        if (target === activeFragment) return
        supportFragmentManager.beginTransaction()
            .hide(activeFragment)
            .show(target)
            .commit()
        activeFragment = target
    }

    fun refreshLibraryTabVisibility() {
        binding.bottomNav.menu.findItem(R.id.nav_library)?.isVisible = settings.libraryEnabled
    }

    fun openExportFromLibrary(slug: String, chatName: String) {
        binding.bottomNav.selectedItemId = R.id.nav_unpack
        switchFragment(unpackFragment)
        unpackFragment.openLibraryExport(slug, chatName)
    }

    private fun handleShareOrViewIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }

        if (uri != null) {
            binding.bottomNav.selectedItemId = R.id.nav_unpack
            switchFragment(unpackFragment)
            unpackFragment.handleIncomingZipUri(uri)
        }
    }
}
