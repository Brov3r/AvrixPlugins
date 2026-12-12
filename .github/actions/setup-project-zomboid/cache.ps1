#Requires -Version 7.4
using namespace System.IO
using namespace System.Security.Cryptography

param(
    [Parameter(Mandatory)]
    [ValidateSet('Fingerprint', 'Encrypt', 'Decrypt')]
    [string] $Operation,
    [string] $JarPath,
    [string] $CachePath,
    [string] $ExpectedSha256
)

$ErrorActionPreference = 'Stop'
$keyError = 'PZ_CACHE_KEY must be the standard Base64 encoding of 32 cryptographically random bytes.'
try {
    $key = [Convert]::FromBase64String($env:PZ_CACHE_KEY)
} catch [FormatException] {
    throw $keyError
}
if ($key.Length -ne 32 -or [Convert]::ToBase64String($key) -cne $env:PZ_CACHE_KEY) {
    throw $keyError
}

if ($Operation -eq 'Fingerprint') {
    [Convert]::ToHexString([SHA256]::HashData($key)).Substring(0, 16)
    return
}

# Cache format v1: 12-byte nonce, 16-byte authentication tag, then ciphertext.
$nonce = [byte[]]::new(12)
$tag = [byte[]]::new(16)
$aes = [AesGcm]::new($key, $tag.Length)
try {
    if ($Operation -eq 'Decrypt') {
        $cache = [File]::OpenRead($CachePath)
        try {
            $cipherLength = $cache.Length - $nonce.Length - $tag.Length
            if ($cipherLength -le 0 -or $cipherLength -gt [Array]::MaxLength) {
                throw 'Encrypted Project Zomboid cache has an invalid length.'
            }
            $ciphertext = [byte[]]::new($cipherLength)
            $cache.ReadExactly($nonce, 0, $nonce.Length)
            $cache.ReadExactly($tag, 0, $tag.Length)
            $cache.ReadExactly($ciphertext, 0, $ciphertext.Length)
        } finally {
            $cache.Dispose()
        }

        $jar = [byte[]]::new($ciphertext.Length)
        try {
            $aes.Decrypt($nonce, $ciphertext, $tag, $jar)
        } catch [CryptographicException] {
            throw 'Encrypted Project Zomboid cache failed authentication; the JAR was not installed.'
        }
    } else {
        $jar = [File]::ReadAllBytes($JarPath)
    }

    $actual = [Convert]::ToHexString([SHA256]::HashData($jar))
    if ($actual -ne $ExpectedSha256) {
        throw "Project Zomboid JAR SHA-256 mismatch ($Operation): expected $ExpectedSha256, got $actual."
    }
    if ($Operation -eq 'Decrypt') {
        [File]::WriteAllBytes($JarPath, $jar)
        return
    }

    [RandomNumberGenerator]::Fill($nonce)
    $ciphertext = [byte[]]::new($jar.Length)
    $aes.Encrypt($nonce, $jar, $ciphertext, $tag)
    $cache = [File]::Create($CachePath)
    try {
        $cache.Write($nonce, 0, $nonce.Length)
        $cache.Write($tag, 0, $tag.Length)
        $cache.Write($ciphertext, 0, $ciphertext.Length)
    } finally {
        $cache.Dispose()
    }
} finally {
    $aes.Dispose()
}
