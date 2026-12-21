#!/usr/bin/env bash
#
# Builds the release of LyricsPlayer.
#
#   ./build.sh            the release APK
#   ./build.sh bundle     the release bundle (.aab)
#   ./build.sh all        both
#
# The release is signed with the keystore below. Its password is asked for (it's never stored anywhere);
# if none is given (just press Enter), the release is built unsigned.
#
# Environment (all optional):
#   LYRICSPLAYER_KEYSTORE            the keystore (default: ~/Documents/state-of-the-art_release.keystore)
#   LYRICSPLAYER_KEY_ALIAS           the key in it (default: state-of-the-art)
#   LYRICSPLAYER_KEYSTORE_PASSWORD   the password of the keystore (instead of being asked for it: e.g. on a build server)
#   LYRICSPLAYER_KEY_PASSWORD        the password of the key, if it's not the same as the keystore's

set -euo pipefail
cd "$(dirname "$0")"

target="${1:-apk}"
case "$target" in
	apk) tasks=(:app:assembleRelease) ;;
	bundle) tasks=(:app:bundleRelease) ;;
	all) tasks=(:app:assembleRelease :app:bundleRelease) ;;
	*) echo "usage: $0 [apk|bundle|all]" >&2; exit 2 ;;
esac

export LYRICSPLAYER_KEYSTORE="${LYRICSPLAYER_KEYSTORE:-$HOME/Documents/state-of-the-art_release.keystore}"
export LYRICSPLAYER_KEY_ALIAS="${LYRICSPLAYER_KEY_ALIAS:-state-of-the-art}"

# checks the password against the keystore, so that a typo doesn't take a whole build to find out about
# (without keytool, it's the build that finds out)
check_password() {
	command -v keytool >/dev/null || return 0
	keytool -list -keystore "$LYRICSPLAYER_KEYSTORE" -alias "$LYRICSPLAYER_KEY_ALIAS" -storepass:env LYRICSPLAYER_KEYSTORE_PASSWORD >/dev/null 2>&1
}

# the password of the keystore
if [ ! -f "$LYRICSPLAYER_KEYSTORE" ]; then
	echo "No keystore at $LYRICSPLAYER_KEYSTORE: the release won't be signed."
	unset LYRICSPLAYER_KEYSTORE_PASSWORD

elif [ -n "${LYRICSPLAYER_KEYSTORE_PASSWORD:-}" ]; then
	if ! check_password; then
		echo "LYRICSPLAYER_KEYSTORE_PASSWORD doesn't open $LYRICSPLAYER_KEYSTORE (key: $LYRICSPLAYER_KEY_ALIAS)." >&2
		exit 1
	fi

elif [ -t 0 ]; then
	echo "Keystore: $LYRICSPLAYER_KEYSTORE"
	for attempt in 1 2 3; do
		read -r -s -p "Keystore password (leave empty to build unsigned): " LYRICSPLAYER_KEYSTORE_PASSWORD
		echo

		[ -z "$LYRICSPLAYER_KEYSTORE_PASSWORD" ] && break
		export LYRICSPLAYER_KEYSTORE_PASSWORD
		check_password && break

		echo "That password doesn't open the keystore." >&2
		LYRICSPLAYER_KEYSTORE_PASSWORD=""
		[ "$attempt" = 3 ] && exit 1
	done

else
	echo "No password given, and no terminal to ask for it: the release won't be signed."
fi

if [ -n "${LYRICSPLAYER_KEYSTORE_PASSWORD:-}" ]; then
	export LYRICSPLAYER_KEYSTORE_PASSWORD
	signed=1
	echo "Building the signed release..."
else
	unset LYRICSPLAYER_KEYSTORE_PASSWORD LYRICSPLAYER_KEY_PASSWORD
	signed=0
	echo "Building the UNSIGNED release..."
fi

# (the configuration cache would keep what the build was configured with on disk, and that includes the passwords...so it's off for this one)
if ! ./gradlew --no-configuration-cache "${tasks[@]}"; then
	[ "$signed" = 1 ] && echo "If it's the key that couldn't be read: its password isn't the keystore's. Give it in LYRICSPLAYER_KEY_PASSWORD." >&2
	exit 1
fi

# what came out of it
echo
if [ "$target" != bundle ]; then
	if [ "$signed" = 1 ]; then echo "signed:   app/build/outputs/apk/release/app-release.apk"
	else echo "UNSIGNED: app/build/outputs/apk/release/app-release-unsigned.apk"
	fi
fi
if [ "$target" != apk ]; then
	if [ "$signed" = 1 ]; then echo "signed:   app/build/outputs/bundle/release/app-release.aab"
	else echo "UNSIGNED: app/build/outputs/bundle/release/app-release.aab"
	fi
fi
