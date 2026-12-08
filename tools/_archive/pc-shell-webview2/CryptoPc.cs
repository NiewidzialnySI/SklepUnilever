using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace SklepUnileverPc;

/// <summary>AES-256-GCM + PBKDF2 wrap — zgodne z docs/pc-login/app.js i SzyfrowanieSesjiPc.kt.</summary>
internal static class CryptoPc
{
    private const int IvLen = 12;
    private const int TagLen = 16;
    private const int KeyLen = 32;
    private const int SaltLen = 16;

    public static string B64UrlEncode(ReadOnlySpan<byte> data)
    {
        return Convert.ToBase64String(data)
            .TrimEnd('=')
            .Replace('+', '-')
            .Replace('/', '_');
    }

    public static byte[] B64UrlDecode(string raw)
    {
        var s = raw.Trim().Replace('-', '+').Replace('_', '/');
        switch (s.Length % 4)
        {
            case 2: s += "=="; break;
            case 3: s += "="; break;
        }
        return Convert.FromBase64String(s);
    }

    public static string LosowyId(int n)
    {
        var bytes = RandomNumberGenerator.GetBytes(n);
        var sb = new StringBuilder(n);
        for (var i = 0; i < n; i++)
            sb.Append(AppConfig.Alfabet[bytes[i] % AppConfig.Alfabet.Length]);
        return sb.ToString();
    }

    public static byte[] GenerujKlucz() => RandomNumberGenerator.GetBytes(KeyLen);

    public static (string salt, string wrap) ZawinKluczKodem(
        string code,
        string sessionId,
        byte[] keyBytes)
    {
        var salt = RandomNumberGenerator.GetBytes(SaltLen);
        var wrapKey = DeriveWrapKey(code, salt);
        var iv = RandomNumberGenerator.GetBytes(IvLen);
        var aad = Encoding.UTF8.GetBytes(sessionId);
        var cipher = new byte[keyBytes.Length];
        var tag = new byte[TagLen];
        using (var aes = new AesGcm(wrapKey, TagLen))
            aes.Encrypt(iv, keyBytes, cipher, tag, aad);

        var packed = new byte[IvLen + cipher.Length + TagLen];
        Buffer.BlockCopy(iv, 0, packed, 0, IvLen);
        Buffer.BlockCopy(cipher, 0, packed, IvLen, cipher.Length);
        Buffer.BlockCopy(tag, 0, packed, IvLen + cipher.Length, TagLen);
        return (B64UrlEncode(salt), B64UrlEncode(packed));
    }

    public static JsonElement DecryptPayload(byte[] aesKey, string encB64, string aad)
    {
        var packed = B64UrlDecode(encB64);
        if (packed.Length < IvLen + TagLen + 1)
            throw new InvalidOperationException("Za krótki ciphertext");

        var iv = packed.AsSpan(0, IvLen);
        var tag = packed.AsSpan(packed.Length - TagLen, TagLen);
        var ct = packed.AsSpan(IvLen, packed.Length - IvLen - TagLen);
        var plain = new byte[ct.Length];
        var aadBytes = Encoding.UTF8.GetBytes(aad);
        using (var aes = new AesGcm(aesKey, TagLen))
            aes.Decrypt(iv, ct, tag, plain, aadBytes);

        using var doc = JsonDocument.Parse(Encoding.UTF8.GetString(plain));
        return doc.RootElement.Clone();
    }

    private static byte[] DeriveWrapKey(string code, byte[] salt)
    {
        var normal = code.Trim().ToUpperInvariant();
        return Rfc2898DeriveBytes.Pbkdf2(
            Encoding.UTF8.GetBytes(normal),
            salt,
            AppConfig.Pbkdf2Iter,
            HashAlgorithmName.SHA256,
            KeyLen);
    }
}
