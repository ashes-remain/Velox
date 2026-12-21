using System.Net.Sockets;
using System.Reflection;
using System.Text;

namespace Velox.Core;

/// <summary>
/// This PC carries the Android app (built in by the build). It can send it to a phone with an older Velox (a normal
/// transfer), and a phone without Velox can download it straight from this PC: its browser opens the QR's address
/// (http://this-PC:47701/velox.apk, Velox's own port, so no new firewall rule).
/// </summary>
public static class ApkShare
{
    static byte[]? _apk;
    static bool _looked;

    /// <summary>The Android app built into this PC version (null in a build made without it).</summary>
    public static byte[]? Apk
    {
        get
        {
            if (_looked) return _apk;
            _looked = true;
            try
            {
                using var st = Assembly.GetExecutingAssembly().GetManifestResourceStream("velox.apk");
                if (st != null) { using var ms = new MemoryStream(); st.CopyTo(ms); _apk = ms.ToArray(); }
            }
            catch (Exception e) { Dbg.Log("apk", e.Message); }
            return _apk;
        }
    }
    public static bool Has => Apk != null;

    /// <summary>The app as a file (to send it as a transfer).</summary>
    public static string? File()
    {
        var a = Apk; if (a == null) return null;
        var dir = Path.Combine(Path.GetTempPath(), "Velox");
        Directory.CreateDirectory(dir);
        var f = Path.Combine(dir, $"Velox-{Proto.Version}.apk");
        try { if (!System.IO.File.Exists(f) || new FileInfo(f).Length != a.Length) System.IO.File.WriteAllBytes(f, a); } catch (Exception e) { Dbg.Log("apk", e.Message); return null; }
        return f;
    }

    /// <summary>The address a phone opens to download the app from this PC (the network it's most likely on).</summary>
    public static string Url(string ip) => $"http://{ip}:{Proto.Port}/velox.apk";

    /// <summary>Answers a browser: the app, or a small page with a download button.</summary>
    public static void Serve(Conn c)
    {
        try
        {
            c.Sock.ReceiveTimeout = 5000;
            var sb = new StringBuilder("GET ");
            int b, n = 0;
            while ((b = c.In.ReadByte()) >= 0 && n++ < 8192) { sb.Append((char)b); if (sb.ToString().EndsWith("\r\n\r\n")) break; }
            var path = sb.ToString().Split(' ').ElementAtOrDefault(1) ?? "/";
            var apk = Apk;
            byte[] body; string type, extra = "";
            if (path.StartsWith("/velox-id"))
            {
                // Who is this? A phone on a hotspot whose name Android hides checks it's the PC it expects.
                type = "application/json";
                body = Encoding.UTF8.GetBytes(Proto.Obj(("id", Node.MyId), ("name", Node.MyName)).ToJsonString());
            }
            else if (apk != null && path.StartsWith("/velox.apk"))
            {
                body = apk; type = "application/vnd.android.package-archive";
                extra = $"Content-Disposition: attachment; filename=\"Velox-{Proto.Version}.apk\"\r\n";
                Dbg.Log("apk", $"a phone is downloading Velox {Proto.Version} ({c.Sock.RemoteEndPoint})");
            }
            else
            {
                type = "text/html; charset=utf-8";
                body = Encoding.UTF8.GetBytes(apk == null
                    ? "<html><body style='font-family:sans-serif;background:#0E0E10;color:#eee;padding:24px'><h2>Velox</h2><p>This PC version doesn't carry the Android app. Get it from github.com/ashes-remain/Velox/releases</p></body></html>"
                    : $"<html><head><meta name='viewport' content='width=device-width'></head><body style='font-family:sans-serif;background:#0E0E10;color:#eee;padding:24px'><h2>⚡ Velox {Proto.Version} for Android</h2><p>From {Environment.MachineName}, no internet needed.</p><p><a href='/velox.apk' style='display:inline-block;background:#FFD21A;color:#111;padding:14px 22px;border-radius:12px;text-decoration:none;font-weight:bold'>Download Velox</a></p><p style='color:#aaa'>Then open it and allow installing from this source.</p></body></html>");
            }
            var head = Encoding.ASCII.GetBytes($"HTTP/1.1 200 OK\r\nContent-Type: {type}\r\nContent-Length: {body.Length}\r\n{extra}Connection: close\r\n\r\n");
            c.Out.Write(head); c.Out.Write(body); c.Out.Flush();
        }
        catch (Exception e) { Dbg.Log("apk", "serve: " + e.Message); }
        finally { c.Dispose(); }
    }
}
