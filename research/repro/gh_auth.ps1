# 运行时从 Windows 凭据管理器读 GitHub token（不落盘）。用法：. .\gh_auth.ps1
$sig = '[DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)] public static extern bool CredReadW(string target, int type, int flags, out IntPtr cred); [DllImport("advapi32.dll")] public static extern void CredFree(IntPtr cred);'
$t = Add-Type -MemberDefinition $sig -Name CredApi2 -Namespace Win32b -PassThru
$ptr = [IntPtr]::Zero
if (-not $t::CredReadW("git:https://github.com", 1, 0, [ref]$ptr)) { throw "CredRead failed" }
$blobSize = [System.Runtime.InteropServices.Marshal]::ReadInt32($ptr, 32)
$blobPtr = [System.Runtime.InteropServices.Marshal]::ReadIntPtr($ptr, 40)
$bytes = New-Object byte[] $blobSize
[System.Runtime.InteropServices.Marshal]::Copy($blobPtr, $bytes, 0, $blobSize)
$script:GhToken = [System.Text.Encoding]::Unicode.GetString($bytes)
$t::CredFree($ptr)
function Invoke-GH([string]$Path, [string]$Method = "GET", $Body = $null) {
    $h = @{ Authorization = "Bearer $script:GhToken"; "User-Agent" = "codex-agent"; Accept = "application/vnd.github+json" }
    $args = @{ Uri = "https://api.github.com$Path"; Headers = $h; Method = $Method }
    if ($Body) { $args.Body = ($Body | ConvertTo-Json -Depth 6); $args.ContentType = "application/json" }
    return Invoke-RestMethod @args
}