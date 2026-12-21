package mohsen.muhammad.minimalist.app.main

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.data.State

class MainActivity : AppCompatActivity() {

	override fun onCreate(savedInstanceState: Bundle?) {

		// night mode + theme
		State.initialize(applicationContext) // initialize the state while we're at it
		AppCompatDelegate.setDefaultNightMode(State.nightMode)
		setTheme(R.style.AppTheme) // replace the splash screen

		super.onCreate(savedInstanceState)
		updateOrientation(resources.configuration)
		setContentView(R.layout.main_activity)

		if (savedInstanceState == null) {
			supportFragmentManager.beginTransaction()
					.replace(R.id.container, MainFragment.newInstance())
					.commitNow()
		}
	}

	// the window changes in place (see MainFragment.onConfigurationChanged)
	override fun onConfigurationChanged(newConfig: Configuration) {
		super.onConfigurationChanged(newConfig)
		updateOrientation(newConfig)
	}

	// a phone is held upright, and that's what the UI is made for. A big screen (an unfolded phone, a tablet) is used whichever way it's held
	private fun updateOrientation(configuration: Configuration) {
		val orientation = if (configuration.smallestScreenWidthDp >= BIG_SCREEN_WIDTH_DP) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
		else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

		if (requestedOrientation != orientation) requestedOrientation = orientation
	}

	// Used for uiMode changes, because otherwise, the transition animations are ignored
	override fun recreate() {
		finish()
		application.startActivity(this.intent)
	}

	companion object {
		private const val BIG_SCREEN_WIDTH_DP = 600
	}
}
