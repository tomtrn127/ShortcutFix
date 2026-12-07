1. Create a new GitHub repo, upload everything in this folder (keep .github/workflows/build.yml).
2. Actions tab -> Build -> wait ~3 min -> download artifact "ShortcutFix-apk".
3. Install the APK, LSPosed -> Modules -> enable Shortcut Fix (scope: System UI only).
4. Reboot (or force stop System UI), lock and wake the phone.
Check LSPosed logs for "[ShortcutFix] hooked SettingsHelper.getShortcutAppList".
