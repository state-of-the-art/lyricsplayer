package mohsen.muhammad.minimalist.app.main

import android.app.SearchManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.provider.MediaStore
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

			handleIntent(intent)
		}
	}

	// (there's only ever one of this activity, so this is how it's asked for something while it's around)
	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handleIntent(intent)
	}

	// another app asked for something to be played: "open with" in a file manager, "play <something>" said to an assistant
	private fun handleIntent(intent: Intent?) {
		if (intent == null) return
		if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return // brought back from the recents: that was played back then

		val fragment = supportFragmentManager.findFragmentById(R.id.container) as? MainFragment ?: return
		when (intent.action) {
			Intent.ACTION_VIEW -> fragment.open(intent.data ?: return)
			MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> fragment.search(intent.getStringExtra(SearchManager.QUERY).orEmpty())
			else -> return
		}

		// that's taken care of...and the activity may be started again with the intent that it has (see recreate)
		if (intent === this.intent) setIntent(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
