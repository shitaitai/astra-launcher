# 发一个版本：更新 version.json → 建 tag/Release → 传 APK → 提交清单
#
# 用法：
#   $env:GH_TOKEN = 'ghp_xxx'
#   .\publish.ps1 -Apk 'D:\astra87\out\罪人舞步旋.apk' -Changelog "修了 xxx"
#
# 参数：
#   -Apk        本地 APK 路径
#   -Changelog  更新日志（多行用 here-string）
#   -Repo       owner/repo，默认读 git remote
#   -DryRun     只写 version.json，不碰 GitHub、不提交
#   -NoPush     不提交本地改动

[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [string]$Changelog = '',
    [string]$Repo = '',
    [string]$Token = $env:GH_TOKEN,
    [switch]$DryRun,
    [switch]$NoPush
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here

# ---------------------------------------------------------------- 版本号
$yml = Join-Path $root 'apktool.yml'
if (-not (Test-Path -LiteralPath $yml)) { throw "找不到 apktool.yml：$yml" }
$y = Get-Content -LiteralPath $yml -Raw
$ver = ([regex]::Match($y, 'versionName:\s*(\S+)')).Groups[1].Value
$code = ([regex]::Match($y, 'versionCode:\s*(\d+)')).Groups[1].Value
if (-not $ver) { throw 'apktool.yml 里没读到 versionName' }
Write-Host "版本 $ver (code $code)"

if (-not (Test-Path -LiteralPath $Apk)) { throw "找不到 APK：$Apk" }
$apkFile = Get-Item -LiteralPath $Apk
Write-Host ("APK {0:N0} 字节 · {1}" -f $apkFile.Length, $apkFile.FullName)

# ---------------------------------------------------------------- 仓库
if (-not $Repo) {
    $u = git -C $here remote get-url origin 2>$null
    if ($u -match 'github\.com[:/]([^/]+)/([^/.]+)') { $Repo = "$($Matches[1])/$($Matches[2])" }
}
if (-not $Repo) { throw '没推到 GitHub 过，先传 -Repo owner/repo' }

$assetName = "astra-$ver.apk"
$dl = "https://github.com/$Repo/releases/download/v$ver/$assetName"

# ---------------------------------------------------------------- sha256
Write-Host '计算 sha256（1.8 GB 要几十秒）…'
$h = (Get-FileHash -LiteralPath $Apk -Algorithm SHA256).Hash.ToLower()

if (-not $Changelog) { $Changelog = "v$ver" }

# ---------------------------------------------------------------- version.json
$vj = [ordered]@{
    version     = $ver
    versionCode = [int]$code
    apk         = $dl
    size        = $apkFile.Length
    sha256      = $h
    date        = (Get-Date).ToString('yyyy-MM-dd')
    changelog   = $Changelog
}
$vjPath = Join-Path $here 'version.json'
($vj | ConvertTo-Json -Depth 4) + "`n" | Set-Content -LiteralPath $vjPath -Encoding utf8NoBOM
Write-Host "已写 $vjPath"

if ($DryRun) { Write-Host 'DryRun：到此为止'; return }

if (-not $Token) { throw '缺 GH_TOKEN（personal access token，勾 repo 权限）' }
$hdr = @{
    Authorization          = "Bearer $Token"
    Accept                 = 'application/vnd.github+json'
    'X-GitHub-Api-Version' = '2022-11-28'
}

# ---------------------------------------------------------------- Release
$tag = "v$ver"
$api = "https://api.github.com/repos/$Repo/releases"

$exist = $null
try { $exist = Invoke-RestMethod -Uri "$api/tags/$tag" -Headers $hdr -Method Get } catch { }
if ($exist) {
    Write-Host "Release $tag 已存在，先删掉重发"
    Invoke-RestMethod -Uri "$api/$($exist.id)" -Headers $hdr -Method Delete | Out-Null
}

$body = @{
    tag_name               = $tag
    name                   = "$ver"
    body                   = $Changelog
    draft                  = $false
    prerelease             = $false
    make_latest            = 'true'
} | ConvertTo-Json
$rel = Invoke-RestMethod -Uri $api -Headers $hdr -Method Post -Body $body -ContentType 'application/json'
Write-Host "Release 建好了：#$($rel.id) $tag"

# ---------------------------------------------------------------- 传 APK（1.8 GB，走 curl 流式，别用 Invoke-WebRequest）
$curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
if (-not $curl) { $curl = 'curl.exe' }
$upUrl = "https://uploads.github.com/repos/$Repo/releases/$($rel.id)/assets?name=$assetName"
Write-Host "上传 $assetName …"
& $curl -sS -X POST -H "Authorization: Bearer $Token" -H 'Content-Type: application/vnd.android.package-archive' --data-binary "@$($apkFile.FullName)" $upUrl
if ($LASTEXITCODE -ne 0) { throw "上传失败（curl $LASTEXITCODE）" }
Write-Host "上传完成：$dl"

# ---------------------------------------------------------------- 提交
if (-not $NoPush) {
    git -C $here add version.json
    git -C $here commit -m "chore: 发布 v$ver" | Out-Null
    git -C $here push origin HEAD 2>&1 | Out-Host
    if ($LASTEXITCODE -ne 0) { Write-Warning 'push 失败，version.json 已改好，手动推一下' }
}

Write-Host "`n发完了：$dl"