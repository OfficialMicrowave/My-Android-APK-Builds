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
g = re.sub(r'compileSdk\s*\{\s*version\s*=\s*release\(37\)\s*\{\s*minorApiLevel\s*=\s*1\s*\}\s*\}',
           'compileSdk 35', g, count=1)
g = re.sub(r'versionCode\s+\d+;\s*versionName\s+"[^"]+"',
           'versionCode 12; versionName "0.5.7-inject"', g, count=1)
app_gradle.write_text(g)
main = root / 'app/src/main/kotlin/swarm/app/MainActivity.kt'
s = main.read_text()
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
    main.write_text(s.replace(old, new))
elif 'swarm_new_task' not in s:
    raise SystemExit('Cannot patch MainActivity.receive() safely: expected block not found')
else:
    print('MainActivity already patched; leaving unchanged')
print('Companion patch applied; compile SDK set to 35')
