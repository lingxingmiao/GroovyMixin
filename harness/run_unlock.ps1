# Applies the sandbox-unlock mixins to the real GroovyScript classes.
# Proves the generated config is accepted by Mixin and every injection point
# resolves against the shipped GroovyScript bytecode.
#
# Paths are relative on purpose: this file is read as ANSI by Windows PowerShell,
# so an absolute path containing non-ASCII characters would be mangled.
param(
    [string]$Config = "gmix.unlock.json"
)

$java8 = Join-Path $env:USERPROFILE ".gradle\jdks\azul_systems__inc_-8-amd64-windows.2\bin\java.exe"
$cache = Join-Path $env:USERPROFILE ".gradle\caches\modules-2\files-2.1"

# Repository root: this script lives in <root>/harness
$root = Split-Path -Parent $PSScriptRoot
$gs   = Join-Path $root "..\GroovyScript-master\build\libs\groovyscript-1.4.3.jar"
$mc   = Join-Path $root "..\GroovyScript-master\build\classes\java\patchedMc"

$parts = @(
  (Join-Path $root "build\classes\java\main")
  (Join-Path $root "build\unlock_harness")
  (Join-Path $root "build\unlock_cfg")
  $gs
  $mc
  "$cache\org.ow2.asm\asm\9.5\dc6ea1875f4d64fbc85e1691c95b96a3d8569c90\asm-9.5.jar"
  "$cache\org.ow2.asm\asm-tree\9.5\fd33c8b6373abaa675be407082fdfda35021254a\asm-tree-9.5.jar"
  "$cache\org.ow2.asm\asm-util\9.5\64b5a1fc8c1b15ed2efd6a063e976bc8d3dc5ffe\asm-util-9.5.jar"
  "$cache\org.ow2.asm\asm-analysis\9.5\490bacc77de7cbc0be1a30bb3471072d705be4a4\asm-analysis-9.5.jar"
  "$cache\org.ow2.asm\asm-commons\9.5\19ab5b5800a3910d30d3a3e64fdb00fd0cb42de0\asm-commons-9.5.jar"
  "$cache\zone.rong\mixinbooter\10.7\3fdfffe4fd446461ea9c3cb044484588997b9dbc\mixinbooter-10.7.jar"
  "$cache\net.minecraft\launchwrapper\1.12\111e7bea9c968cdb3d06ef4632bf7ff0824d0f36\launchwrapper-1.12.jar"
  "$cache\com.google.code.gson\gson\2.9.1\2cc2131b98ebfb04e2b2c7dfb84431f4045096b\gson-2.9.1.jar"
  "$cache\com.google.guava\guava\21.0\3a3d111be1be1b745edfa7d91678a12d7ed38709\guava-21.0.jar"
  "$cache\org.apache.logging.log4j\log4j-api\2.0-beta9\1dd66e68cccd907880229f9e2de1314bd13ff785\log4j-api-2.0-beta9.jar"
  "$cache\org.apache.logging.log4j\log4j-core\2.0-beta9\678861ba1b2e1fccb594bb0ca03114bb05da9695\log4j-core-2.0-beta9.jar"
  "$cache\net.sf.jopt-simple\jopt-simple\5.0.4\4fdac2fbe92dfad86aa6e9301736f6b4342a3f5c\jopt-simple-5.0.4.jar"
  "$cache\net.minecraftforge\forge\1.12.2-14.23.5.2864\d0ab8e116da0e50c6e6099791f97772a08469626\forge-1.12.2-14.23.5.2864-universal.jar"
)

$existing = @()
foreach ($p in $parts) {
    if (Test-Path -LiteralPath $p) { $existing += (Resolve-Path -LiteralPath $p).Path }
    else { Write-Host "MISSING ON CLASSPATH: $p" }
}
$cp = $existing -join ';'

# The game directory holds the unlock request, which the mixin plugin consults.
$gameDir = Join-Path $root "build\fake_game"
Write-Host "classpath entries: $($existing.Count)"
Write-Host "game dir: $gameDir"

$javaArgs = @(
  "-Dmixin.debug=true"
  "-Dgmix.harness.gameDir=$gameDir"
  "-Dgmix.harness.extraDir=$(Join-Path $root 'build\unlock_cfg')"
  "-cp"
  $cp
  "com.fengmang.gmix.test.UnlockHarness"
  $Config
  "com.cleanroommc.groovyscript.sandbox.security.GroovySecurityManager"
  "com.cleanroommc.groovyscript.helper.GroovyFile"
)

& $java8 @javaArgs
