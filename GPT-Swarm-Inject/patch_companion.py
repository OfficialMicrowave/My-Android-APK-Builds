from pathlib import Path
import re, sys
root = Path(sys.argv[1])
settings = root / 'settings.gradle'
s = settings.read_text()
if 'include ":inject"' not in s:
    s = s.replace('dependencyResolutionManagement { repositories { google(); mavenCentral() } }',
                  'dependencyResolutionManagement { repositories { google(); mavenCentral(); maven { url "https://api.xposed.info/" } } }')
    s = s.replace('include ":app"', 'include ":app", ":inject"')
settings.write_text(s)
app_gradle = root / 'app/build.gradle'
g = app_gradle.read_text()
g = re.sub(r'versionCode\s+\d+;\s*versionName\s+"[^"]+"',
           'versionCode 12; versionName "0.5.7-inject"', g, count=1)
g = g.replace('applicationId "swarm.app"', 'applicationId "swarm.inject.edition"')
if 'applicationId "swarm.inject.edition"' not in g:
    raise SystemExit('Could not set isolated Inject Edition applicationId')
app_gradle.write_text(g)
main = root / 'app/src/main/kotlin/swarm/app/MainActivity.kt'
s = main.read_text()
s = s.replace('private var theme by mutableIntStateOf(0)', 'private var themeMode by mutableIntStateOf(0)')
s = s.replace('theme = app.prefs.getInt("theme", 0)', 'themeMode = app.prefs.getInt("theme", 0)')
s = s.replace('remember(baseConfiguration, theme)', 'remember(baseConfiguration, themeMode)')
s = s.replace('if (theme == 0)', 'if (themeMode == 0)')
s = s.replace('if (theme == 2)', 'if (themeMode == 2)')
s = s.replace('FilterChip(theme == i, { theme = i;', 'FilterChip(themeMode == i, { themeMode = i;')
if 'private var theme by mutableIntStateOf(0)' in s or 'FilterChip(theme == i' in s:
    raise SystemExit('Theme state rename incomplete')
old = '''    private fun receive(i: Intent) {
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { deliver(it.toString(), 0, true) }
        }
    }'''
new = '''    private fun receive(i: Intent) {
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { shared ->
                val text = shared.toString()
                if (i.getBooleanExtra("swarm_new_task", false)) {
                    if (text.isBlank()) return@let
                    current = 0
                    draft = text.take(50000)
                    tick++
                    toast("Текст перенесён в GPT Swarm. Проверьте задачу и нажмите отправку.")
                } else deliver(text, 0, true)
            }
        }
    }'''
if old in s:
    s = s.replace(old, new)
elif 'swarm_new_task' not in s:
    raise SystemExit('Cannot patch MainActivity.receive() safely: expected block not found')
main.write_text(s)

secrets = root / 'app/src/main/java/swarm/app/Secrets.java'
s = secrets.read_text()
old = '            if (legacy != null && !legacy.isEmpty()) save(p, legacy);'
new = '''            if (legacy != null && !legacy.isEmpty()) {
                try { save(p, legacy); }
                catch (Exception e) { android.util.Log.w("GPTSwarm", "Не удалось перенести старый API-ключ в Android Keystore; повторим при следующем запуске", e); }
            }'''
if old in s:
    secrets.write_text(s.replace(old, new))
elif 'Не удалось перенести старый API-ключ в Android Keystore' not in s:
    raise SystemExit('Cannot patch Secrets.java migration safely: expected line not found')
print('Inject Edition is isolated under swarm.inject.edition')
