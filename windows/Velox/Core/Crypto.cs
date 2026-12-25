using System.Security.Cryptography;
using System.Text;

namespace Velox.Core;

/// <summary>
/// The locks of v0.2.4, the same ones on phone and PC (Crypto.kt): P-256 keys (public ones as 64 raw bytes), ECDSA
/// signatures over SHA-256, ECDH, HKDF-SHA256 and AES-256-GCM. No Windows in here, so it's tested against the phone's
/// code on its own.
/// </summary>
public static class Crypto
{
    public static byte[] Random(int n) => RandomNumberGenerator.GetBytes(n);
    public static string B64(byte[] b) => Convert.ToBase64String(b);
    public static byte[] Un64(string s) { try { return Convert.FromBase64String(s); } catch { return Array.Empty<byte>(); } }
    public static byte[] Join(params byte[][] parts) { var r = new byte[parts.Sum(p => p.Length)]; int i = 0; foreach (var p in parts) { p.CopyTo(r, i); i += p.Length; } return r; }
    public static byte[] Sha(params byte[][] parts) => SHA256.HashData(Join(parts));

    /// <summary>x and y, 32 bytes each.</summary>
    public static byte[] Raw(ECParameters p) => Join(p.Q.X!, p.Q.Y!);
    static ECParameters Pub(byte[] raw)
    {
        if (raw.Length != 64) throw new CryptographicException("bad key");
        return new ECParameters { Curve = ECCurve.NamedCurves.nistP256, Q = new ECPoint { X = raw[..32], Y = raw[32..] } };
    }
    public static byte[] Sign(ECDsa key, byte[] data) => key.SignData(data, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
    public static bool Verify(byte[] rawPub, byte[] data, byte[] sig)
    {
        try { using var k = ECDsa.Create(Pub(rawPub)); return k.VerifyData(data, sig, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence); }
        catch { return false; }
    }

    /// <summary>A throwaway key for one meeting.</summary>
    public sealed class Eph : IDisposable
    {
        readonly ECDiffieHellman _k = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        public byte[] Pub { get; }
        public Eph() => Pub = Raw(_k.ExportParameters(false));
        public byte[] Agree(byte[] theirRaw) { using var o = ECDiffieHellman.Create(Crypto.Pub(theirRaw)); return _k.DeriveRawSecretAgreement(o.PublicKey); }
        public void Dispose() => _k.Dispose();
    }

    /// <summary>12 random bytes, then the locked data with its 16-byte seal.</summary>
    public static byte[] Seal(byte[] key, byte[] data, string about)
    {
        var iv = Random(12); var ct = new byte[data.Length]; var tag = new byte[16];
        using var g = new AesGcm(key, 16); g.Encrypt(iv, data, ct, tag, Encoding.UTF8.GetBytes(about));
        return Join(iv, ct, tag);
    }
    /// <summary>Null when it was changed on the way, or locked with another key.</summary>
    public static byte[]? Open(byte[] key, byte[] box, string about)
    {
        try
        {
            if (box.Length < 28) return null;
            var pt = new byte[box.Length - 28];
            using var g = new AesGcm(key, 16); g.Decrypt(box.AsSpan(0, 12), box.AsSpan(12, pt.Length), box.AsSpan(box.Length - 16), pt, Encoding.UTF8.GetBytes(about));
            return pt;
        }
        catch { return null; }
    }

    /// <summary>
    /// What two devices agree on at a meeting. Each side is its device key (64), a throwaway key (64) and a random number
    /// (16). Code: six digits, the same on both screens if nobody stands in between; Key: locks what goes between them.
    /// </summary>
    public sealed record Met(byte[] Key, string Code);
    public sealed record Side(byte[] Pub, byte[] EphPub, byte[] Nonce)
    {
        public byte[] All => Join(Pub, EphPub, Nonce);
        /// <summary>Told before anything else, so nobody can pick a number that makes the code fit.</summary>
        public byte[] Commit => Sha(Encoding.UTF8.GetBytes("velox-commit"), All);
    }
    public static Met Meet(Side mine, Eph myEph, Side theirs)
    {
        bool less = mine.Pub.AsSpan().SequenceCompareTo(theirs.Pub) < 0;
        var (first, second) = less ? (mine, theirs) : (theirs, mine);
        var h = Sha(Encoding.UTF8.GetBytes("velox-meet"), first.All, second.All);
        long n = (((long)h[0] << 24) | ((long)h[1] << 16) | ((long)h[2] << 8) | h[3]) % 1_000_000;
        var d = n.ToString("000000");
        return new Met(HKDF.DeriveKey(HashAlgorithmName.SHA256, myEph.Agree(theirs.EphPub), 32, h, Encoding.UTF8.GetBytes("velox-key")), d[..3] + " " + d[3..]);
    }
    /// <summary>How fast one core locks data here, for the later decision about locking whole files.</summary>
    public static double Speed()
    {
        var key = Random(32); var iv = new byte[12]; var tag = new byte[16]; var d = new byte[1 << 20]; var o = new byte[1 << 20];
        using var g = new AesGcm(key, 16); var sw = System.Diagnostics.Stopwatch.StartNew(); int n = 0;
        while (sw.ElapsedMilliseconds < 150) { g.Encrypt(iv, d, o, tag); n++; }
        return n * (double)d.Length / 1e6 / sw.Elapsed.TotalSeconds;
    }

    /// <summary>What a device signs with its own key: everything of this meeting that's its own, and the other side's promise.</summary>
    public static byte[] Signed(Side mine, byte[] theirCommit) => Join(Encoding.UTF8.GetBytes("velox-auth"), mine.All, theirCommit);
}
