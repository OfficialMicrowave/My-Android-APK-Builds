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
app_gradle.write_text(g)
main = root / 'app/src/main/kotlin/swarm/app/MainActivity.kt'
s = main.read_text()
# Activity already defines setTheme(int); rename the Compose state property to avoid a JVM setter collision.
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
print('Companion patch applied; compile SDK 37.1 retained; theme state collision fixed')
