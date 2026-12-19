#Requires -Version 5

#
# To run this script remotely type this in your PowerShell
# (where <args>... are the arguments you want to pass to JBang):
#   iex "& { $(iwr -useb https://ps.jbang.dev) } <args>..."
#
# An alternative way is to type:
#   & ([scriptblock]::Create($(iwr -useb https://ps.jbang.dev))) <args>...
# Which even allows you to store the command in a variable for re-use:
#   $jbang = ([scriptblock]::Create($(iwr -useb https://ps.jbang.dev)))
#   & $jbang <args>...
#

$old_erroractionpreference=$erroractionpreference
$erroractionpreference='stop'
$old_progresspreference=$global:progresspreference
$global:progresspreference='SilentlyContinue'

# Check that we're running the correct PowerShell
if (($PSVersionTable.PSVersion.Major) -lt 5) {
    [Console]::Error.WriteLine("PowerShell 5 or later is required to run. For instruction on how to update,")
    [Console]::Error.WriteLine("see: https://docs.microsoft.com/en-us/powershell/scripting/setup/installing-windows-powershell")
    exit 1
}

# Check that the correct Execution Policy is set. This matters when we're run through
# Invoke-Expression (the install one-liner), which ignores the policy, while the
# installed jbang.ps1 would then be blocked by it.
$allowedExecutionPolicy = @('Unrestricted', 'RemoteSigned', 'ByPass')
try {
    $executionPolicy = Get-ExecutionPolicy
} catch {
    # Windows PowerShell started (indirectly) from PowerShell 7 inherits its
    # PSModulePath and then fails to autoload PowerShell 7's Security module, so
    # load the one that comes with the PowerShell we're running in
    Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Security')
    $executionPolicy = Get-ExecutionPolicy
}
if ($executionPolicy.ToString() -notin $allowedExecutionPolicy) {
    [Console]::Error.WriteLine("PowerShell requires an execution policy in [$($allowedExecutionPolicy -join ", ")] to continue.")
    [Console]::Error.WriteLine("For example, to set the execution policy to 'RemoteSigned' please run :")
    [Console]::Error.WriteLine("'Set-ExecutionPolicy RemoteSigned -scope CurrentUser'")
    exit 1
}

if ([System.Enum]::GetNames([System.Net.SecurityProtocolType]) -notcontains 'Tls12') {
    [Console]::Error.WriteLine(".NET Framework 4.5 or later is required to run. For instructions on how to update,")
    [Console]::Error.WriteLine("see: https://www.microsoft.com/net/download")
    exit 1
}

# The Java version to install when it's not installed on the system yet
if (-not (Test-Path env:JBANG_DEFAULT_JAVA_VERSION)) { $javaVersion='17' } else { $javaVersion=$env:JBANG_DEFAULT_JAVA_VERSION }

$os='windows'
$arch='x64'
$libc_type='c_std_lib'

if (-not (Test-Path env:JBANG_JDK_VENDOR)) {
    if (($javaVersion -eq 8) -or ($javaVersion -eq 11) -or ($javaVersion -ge 17)) {
        $distro='temurin'
    } else {
        $distro='aoj'
    }
} else {
    $distro=$env:JBANG_JDK_VENDOR
}

if (-not (Test-Path env:JBANG_DIR)) { $JBDIR="$env:userprofile\.jbang" } else { $JBDIR=$env:JBANG_DIR }
if (-not (Test-Path env:JBANG_CACHE_DIR)) { $TDIR="$JBDIR\cache" } else { $TDIR=$env:JBANG_CACHE_DIR }
if ($env:JBANG_CACHE_DIR_JDKS) { $JDKS_DIR=$env:JBANG_CACHE_DIR_JDKS } else { $JDKS_DIR="$TDIR\jdks" }
if ($env:JBANG_CACHE_DIR_URLS) { $URLS_DIR=$env:JBANG_CACHE_DIR_URLS } else { $URLS_DIR="$TDIR\urls" }
if (-not (Test-Path env:JBANG_USE_NATIVE)) { $env:JBANG_USE_NATIVE="false" }

# Base URL for downloading JBang releases.
# Override for testing or corporate mirrors.
# Example: $env:JBANG_DOWNLOAD_BASEURL='http://localhost:18080'
if (-not (Test-Path env:JBANG_DOWNLOAD_BASEURL)) { $jbangDownloadBaseUrl='https://www.jbang.dev/releases' } else { $jbangDownloadBaseUrl=$env:JBANG_DOWNLOAD_BASEURL }

# Base URL for downloading the bootstrap JDK (foojay Disco API).
# Override for testing or corporate mirrors.
# Example: $env:JBANG_JDK_DOWNLOAD_BASEURL='http://localhost:18080'
if (-not $env:JBANG_JDK_DOWNLOAD_BASEURL) { $jdkDownloadBaseUrl='https://api.foojay.io' } else { $jdkDownloadBaseUrl=$env:JBANG_JDK_DOWNLOAD_BASEURL }
if ($jdkDownloadBaseUrl -cnotlike 'https://*' -and $jdkDownloadBaseUrl -cnotmatch '^http://(localhost|127\.0\.0\.1|\[::1\])(:[0-9]+)?(/|$)') {
    throw 'JBANG_JDK_DOWNLOAD_BASEURL requires HTTPS except on loopback'
}

# Number of retry attempts for downloads
if (-not (Test-Path env:JBANG_DOWNLOAD_RETRY)) { $downloadRetry=5 } else { $downloadRetry=[int]$env:JBANG_DOWNLOAD_RETRY }
if (-not (Test-Path env:JBANG_DOWNLOAD_RETRY_DELAY)) { $downloadRetryDelay=0 } else { $downloadRetryDelay=[int]$env:JBANG_DOWNLOAD_RETRY_DELAY }

# URL of a JBang release asset, honoring JBANG_DOWNLOAD_BASEURL and JBANG_DOWNLOAD_VERSION
function Get-ReleaseUrl {
    param([string]$bundleName)
    if (-not (Test-Path env:JBANG_DOWNLOAD_VERSION)) {
        return "$jbangDownloadBaseUrl/latest/download/$bundleName"
    }
    # Numeric versions get a 'v' prefix (e.g. 0.120.0 -> v0.120.0); named
    # release tags (e.g. 'early-access', '1.0.0-rc1') are used as-is.
    if ($env:JBANG_DOWNLOAD_VERSION -match '^[0-9]+(\.[0-9]+)*$') {
        $jbtag = "v$env:JBANG_DOWNLOAD_VERSION"
    } else {
        $jbtag = $env:JBANG_DOWNLOAD_VERSION
    }
    return "$jbangDownloadBaseUrl/download/$jbtag/$bundleName"
}

function Invoke-Download {
    param([string]$url, [string]$outFile, [switch]$NativeBundle)
    $attempt=0
    while ($true) {
        $attempt++
        try {
            Invoke-WebRequest -UseBasicParsing "$url" -OutFile "$outFile"
            return $true
        } catch {
            if ($NativeBundle -and $_.Exception.Response.StatusCode -eq 404) {
                return $null
            }
            if ($attempt -gt $downloadRetry) {
                return $false
            }
            if ($downloadRetryDelay -gt 0) {
                $sleepSeconds = $downloadRetryDelay
            } else {
                # Exponential backoff: 1, 2, 4, 8, ...
                $sleepSeconds = [Math]::Pow(2, $attempt - 1)
            }
            [Console]::Error.WriteLine("Download $attempt/$($downloadRetry + 1) failed. Retry in $sleepSeconds second(s)...")
            if ($attempt -eq 1) {
                [Console]::Error.WriteLine("(Set JBANG_DOWNLOAD_RETRY=0 to disable retries)")
            }
            Start-Sleep -Seconds $sleepSeconds
        }
    }
}

# Function to execute jbang (either native binary or JAR) and handle output
function Invoke-JBang {
    param([string]$binaryPath, [string]$jarPath, [string]$javaExec, [Parameter(ValueFromRemainingArguments=$true)]$args)
    
    $oldShell, $oldNotty, $oldCmd, $oldLegacy=$env:JBANG_RUNTIME_SHELL, $env:JBANG_STDIN_NOTTY, $env:JBANG_LAUNCH_CMD, $env:JBANG_PS_LEGACY_ARGUMENT_PASSING
    # Restore the variables also when the call fails, for example when java.exe
    # cannot start, so that they do not stay in the session of the caller.
    try {
      $env:JBANG_RUNTIME_SHELL, $env:JBANG_STDIN_NOTTY, $env:JBANG_LAUNCH_CMD="powershell", $MyInvocation.ExpectingInput, $PSCommandPath

      # Windows PowerShell 5.1 drops an empty argument when it calls a native
      # program. PowerShell 7 does the same before 7.3, or when
      # $PSNativeCommandArgumentPassing is 'Legacy'. Then pass '""', which arrives
      # as an empty argument. JBANG_PS_LEGACY_ARGUMENT_PASSING tells JBang to do
      # the same in the command that it generates.
      $passing = Get-Variable PSNativeCommandArgumentPassing -ValueOnly -ErrorAction SilentlyContinue
      if ($null -eq $passing -or "$passing" -eq 'Legacy') {
        $env:JBANG_PS_LEGACY_ARGUMENT_PASSING="true"
        $args = @($args | ForEach-Object { if ($_ -is [string] -and $_ -eq '') { '""' } else { $_ } })
      } else {
        $env:JBANG_PS_LEGACY_ARGUMENT_PASSING="false"
      }
    
      if ($binaryPath) {
          # Run native binary
          $output = & "$binaryPath" $args
          $err=$LASTEXITCODE
      } else {
          # Run JAR
          $output = & "$javaExec" $env:JBANG_JAVA_OPTIONS -jar "$jarPath" $args
          $err=$LASTEXITCODE
      }
    
      $erroractionpreference=$old_erroractionpreference
      $global:progresspreference=$old_progresspreference
    
      if ($err -eq 255) {
        Invoke-Expression "& $output"
      } elseif ($output -ne "") {
        Write-Output $output
      }
    } finally {
      $env:JAVA_HOME, $env:JBANG_RUNTIME_SHELL, $env:JBANG_STDIN_NOTTY, $env:JBANG_LAUNCH_CMD, $env:JBANG_PS_LEGACY_ARGUMENT_PASSING=$oldJavaHome, $oldShell, $oldNotty, $oldCmd, $oldLegacy
    }
}

# the native binary is always x64: GraalVM can't build for Windows ARM64,
# and ARM64 Windows runs the x64 binary under emulation
$jbang_arch = "x64"

$nativeUpdatePath = "$PSScriptRoot\jbang.bin-windows-${jbang_arch}.exe.new"
if (Test-Path $nativeUpdatePath) {
  # keep the staged update if the exe is still locked (e.g. another jbang
  # running) so it is retried on the next run instead of aborting startup
  try {
    Move-Item -Path $nativeUpdatePath -Destination "$PSScriptRoot\jbang.bin-windows-${jbang_arch}.exe" -Force
  } catch {
    [Console]::Error.WriteLine("WARNING: could not apply staged JBang update, it will be retried on the next run: $($_.Exception.Message)")
  }
}

# resolve native binary or jar path from script location
$binaryPath=""
$jarPath=""
if ($env:JBANG_USE_NATIVE -eq "true") {
  # Look for platform-specific native binary first, then fall back to jbang.bin.exe
  if (Test-Path "$PSScriptRoot\jbang.bin-windows-${jbang_arch}.exe") {
    $binaryPath="$PSScriptRoot\jbang.bin-windows-${jbang_arch}.exe"
  } elseif (Test-Path "$PSScriptRoot\jbang.bin.exe") {
    $binaryPath="$PSScriptRoot\jbang.bin.exe"
  }
}
if (-not $binaryPath) {
  # Fall back to JAR if no native binary found or native binary disabled
  if (Test-Path "$PSScriptRoot\jbang.jar") {
    $jarPath="$PSScriptRoot\jbang.jar"
  } elseif (Test-Path "$PSScriptRoot\.jbang\jbang.jar") {
    $jarPath="$PSScriptRoot\.jbang\jbang.jar"
  }
  if ($env:JBANG_USE_NATIVE -eq "true" -and $jarPath -and -not $env:_JBANG_NATIVE_WARNED) {
    [Console]::Error.WriteLine("WARNING: JBang native binary (jbang.bin-windows-${jbang_arch}.exe or jbang.bin.exe) not found in $PSScriptRoot")
  }
}
if (-not $binaryPath -and -not $jarPath) {
  if (-not (Test-Path "$JBDIR\bin\jbang.jar") -or -not (Test-Path "$JBDIR\bin\jbang.ps1")) {
    New-Item -ItemType Directory -Force -Path "$URLS_DIR" >$null 2>&1
    $dlVersion = if ($env:JBANG_DOWNLOAD_VERSION) { $env:JBANG_DOWNLOAD_VERSION } else { 'latest' }
    $ok = $null
    if (Test-Path env:JBANG_DOWNLOAD_URL) {
        $jburl=$env:JBANG_DOWNLOAD_URL
    } elseif ($env:JBANG_USE_NATIVE -eq "true") {
        $jburl = Get-ReleaseUrl "jbang-windows-${jbang_arch}.zip"
        [Console]::Error.WriteLine("Downloading JBang $dlVersion from $jburl...")
        $ok = Invoke-Download "$jburl" "$URLS_DIR\jbang.zip" -NativeBundle
        if ($null -eq $ok) {
            [Console]::Error.WriteLine("WARNING: No native JBang bundle available for windows-${jbang_arch}, falling back to the jar")
            $jburl = Get-ReleaseUrl "jbang.zip"
        }
    } else {
        $jburl = Get-ReleaseUrl "jbang.zip"
    }
    if ($null -eq $ok) {
        [Console]::Error.WriteLine("Downloading JBang $dlVersion from $jburl...")
        $ok = Invoke-Download "$jburl" "$URLS_DIR\jbang.zip"
    }
    if (-not $ok) {
        [Console]::Error.WriteLine("Error downloading JBang from $jburl to $URLS_DIR\jbang.zip")
        exit 1
    }
    [Console]::Error.WriteLine("Installing JBang...")
    Remove-Item -LiteralPath "$URLS_DIR\jbang" -Force -Recurse -ErrorAction Ignore >$null 2>&1
    try {
      # Windows PowerShell started (indirectly) from PowerShell 7 inherits its
      # PSModulePath and autoloads PowerShell 7's Archive module, which fails
      # there, so load the one that comes with the PowerShell we're running in
      if ($PSVersionTable.PSVersion.Major -le 5) { Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Archive') }
      # Expand-Archive resolves an existing destination as a wildcard even with -LiteralPath.
      Expand-Archive -LiteralPath "$URLS_DIR\jbang.zip" -DestinationPath ([WildcardPattern]::Escape($URLS_DIR)); $ok=$?
    } catch {
      $ok=$false
      $err=$_
    }
    if (-not ($ok)) {
      [Console]::Error.WriteLine("Error unzipping JBang from $URLS_DIR\jbang.zip to $URLS_DIR")
      [Console]::Error.WriteLine($err)
      exit 1
    }
    New-Item -ItemType Directory -Force -Path "$JBDIR\bin" >$null 2>&1
    Remove-Item -LiteralPath "$JBDIR\bin\jbang" -Force -ErrorAction Ignore >$null 2>&1
    Remove-Item -Path "$JBDIR\bin\jbang.*" -Force -ErrorAction Ignore >$null 2>&1
    Get-ChildItem -LiteralPath "$URLS_DIR\jbang\bin" -Force | Copy-Item -Destination "$JBDIR\bin" -Force >$null 2>&1
  }
  . "$JBDIR\bin\jbang.ps1" @args
  break
}
if (Test-Path "$jarPath.new") {
  # a new jbang version was found, we replace the old one with it; keep it
  # for the next run if the jar is still locked instead of aborting startup
  try {
    Move-Item -Path "$jarPath.new" -Destination "$jarPath" -Force
  } catch {
    [Console]::Error.WriteLine("WARNING: could not apply staged JBang update, it will be retried on the next run: $($_.Exception.Message)")
  }
}

# Find/get a JDK (only needed for JAR execution)
$JAVA_EXEC=""
$oldJavaHome=$env:JAVA_HOME
if (-not $binaryPath) {
  if (Test-Path env:JAVA_HOME) {
    # Determine if a (working) JDK is available in JAVA_HOME
    if (Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe") {
      $JAVA_EXEC="$env:JAVA_HOME\bin\java.exe"
    } else {
      [Console]::Error.WriteLine("JAVA_HOME is set but does not seem to point to a valid Java JDK")
    }
  }
  if ($JAVA_EXEC -eq "") {
    # Determine if a (working) JDK is available on the PATH
    $ok=$false; try { if (Get-Command "javac") { $ok=$true } } catch {}
    if ($ok) {
      $env:JAVA_HOME=""
      $JAVA_EXEC="java.exe"
    } elseif (Test-Path -LiteralPath "$JBDIR\currentjdk\bin\javac.exe") {
      $env:JAVA_HOME="$JBDIR\currentjdk"
      $JAVA_EXEC="$JBDIR\currentjdk\bin\java"
    } else {
      $env:JAVA_HOME="$JDKS_DIR\$javaVersion"
      $JAVA_EXEC="$env:JAVA_HOME\bin\java.exe"
      # Check if we installed a JDK before
      if (-not (Test-Path -LiteralPath "$JDKS_DIR\$javaVersion")) {
        # If not, download and install it
        New-Item -ItemType Directory -Force -Path "$JDKS_DIR" >$null 2>&1
        [Console]::Error.WriteLine("Downloading JDK $javaVersion. Be patient, this can take several minutes...")
        $jdkurl="$jdkDownloadBaseUrl/disco/v3.0/directuris?distro=$distro&javafx_bundled=false&libc_type=$libc_type&archive_type=zip&operating_system=$os&package_type=jdk&version=$javaVersion&architecture=$arch&latest=available"
        $ok = Invoke-Download "$jdkurl" "$JDKS_DIR\bootstrap-jdk.zip"
        if (-not ($ok)) { [Console]::Error.WriteLine("Error downloading JDK from $jdkurl"); exit 1 }
        [Console]::Error.WriteLine("Installing JDK $javaVersion...")
        Remove-Item -LiteralPath "$JDKS_DIR\$javaVersion.tmp" -Force -Recurse -ErrorAction Ignore >$null 2>&1
        try {
          # see the note at the JBang unzip above
          if ($PSVersionTable.PSVersion.Major -le 5) { Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Archive') }
          New-Item -ItemType Directory -Path "$JDKS_DIR\$javaVersion.tmp" >$null
          Expand-Archive -LiteralPath "$JDKS_DIR\bootstrap-jdk.zip" -DestinationPath ([WildcardPattern]::Escape("$JDKS_DIR\$javaVersion.tmp")); $ok=$?
        } catch { $ok=$false }
        if (-not ($ok)) { [Console]::Error.WriteLine("Error installing JDK"); exit 1 }
        $dirs=Get-ChildItem -Directory -LiteralPath "$JDKS_DIR\$javaVersion.tmp"
        foreach ($d in $dirs) {
          Get-ChildItem -LiteralPath $d.FullName -Force | Move-Item -Destination "$JDKS_DIR\$javaVersion.tmp" -Force
        }
        # Check if the JDK was installed properly
        # Resolve javac relative to bin so extension lookup doesn't expand wildcards in the cache path.
        $ok=$false
        try {
          Push-Location -LiteralPath "$JDKS_DIR\$javaVersion.tmp\bin"
          try { & ./javac -version >$null 2>&1; $ok=$true } finally { Pop-Location }
        } catch {}
        if (-not ($ok)) { [Console]::Error.WriteLine("Error installing JDK"); exit 1 }
        # Windows can briefly keep the just-run javac locked after it exits.
        for ($attempt=1; ; $attempt++) {
          try {
            Rename-Item -LiteralPath "$JDKS_DIR\$javaVersion.tmp" -NewName "$javaVersion" -ErrorAction Stop
            break
          } catch {
            if ($attempt -ge 10) {
              $env:JAVA_HOME=$oldJavaHome
              throw "Error installing JDK: $_"
            }
            Start-Sleep -Milliseconds 500
          }
        }
        # Set the current JDK
        & {
          $PSNativeCommandUseErrorActionPreference = $false
          & "$JAVA_EXEC" -jar "$jarPath" jdk default $javaVersion
        }
        if ($LASTEXITCODE -ne 0) {
          [Console]::Error.WriteLine("WARNING: Could not set the default JDK. Continuing with $env:JAVA_HOME. If your cache is on a network drive, set JBANG_CACHE_DIR_JDKS to a local directory.")
        }
      }
    }
  }
}

# Execute jbang
Invoke-JBang -binaryPath $binaryPath -jarPath $jarPath -javaExec $JAVA_EXEC -args $args
