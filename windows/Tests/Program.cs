using Velox.Core;

int bad = 0;
void Same<T>(T want, T got, string what) { if (!Equals(want, got)) { bad++; Console.WriteLine($"WRONG {what}: wanted {want}, got {got}"); } }

// ---------------- nothing with a name or an address gets into a recording ----------------
var h = new NameHider();
h.Add("My Home-5G", "(router)"); h.Add("Anna's Phone", "(device)"); h.Add("WORKPC-77", "(this PC)"); h.Add("WORKPC", "(this PC)"); h.Add("WORKPC_HS", "(hotspot)");
foreach (var s in new[]
{
    "on My Home-5G, channel 36", "this PC isn't on My Home-5G any more: going back", "back on my home-5g after 2 s", "Anna's Phone joins WORKPC", "WORKPC_HS is open",
    "joined DIRECT-vx-ABC123: 192.168.49.1 → 192.168.49.20", "addr aa:bb:cc:dd:ee:0f and AA-BB-CC-DD-EE-0F and AABBCCDDEE0F", "\"Some Stranger's TV\" wants to join", "in sight after 1.0 s: \"Living room TV\" · paired: False",
    "looking for \"WORKPC-77\": not in sight (found: Kitchen TV, Hall TV)", "SSID = Neighbour 24", "ssid: \"Cafe next door\" rssi -60", "4D7920486F6D652D3547 in bytes", "address fe80::1234:5678:9abc:def0 up", "pairing with \"Someone\": Paired"
})
{
    var t = h.Hide(s);
    foreach (var n in new[] { "home-5g", "anna", "workpc", "direct-", "192.168", "aa:bb", "aa-bb", "aabbcc", "stranger", "living", "kitchen", "hall tv", "neighbour", "cafe", "4d79", "fe80", "someone" })
        if (t.Contains(n, StringComparison.OrdinalIgnoreCase)) { bad++; Console.WriteLine($"LEAK {n}: {t}"); }
}
// What has to stay readable.
foreach (var s in new[] { "router link 866/720 Mbit/s, channel 36", "driver 26.40.3.72 of 1-15-2026", "bytes 123456789012", "group: Aborted after 0.0 s (Success)", "12:34:56.789 state", "class {50127dc3-0f36-415e-a6cc-4cb3be910b65}" }) Same(s, h.Hide(s), "kept as it is");

// ---------------- the wait after a route was set up ----------------
(bool ok, long took) Wait(bool router, long arrives, bool active) { long t = 0; var ok = LinkWait.Up(router, () => t >= arrives, () => active, () => t, ms => t += ms); return (ok, t); }
Same((true, 0L), Wait(false, 0, true), "active already");
Same((true, 3_000L), Wait(false, 3_000, true), "the connection arrives after a moment");
Same((false, 0L), Wait(false, 99_000, false), "a failure isn't waited for");
Same((true, 20_000L), Wait(false, 99_000, true), "up, and the connection never came: 20 s at most");
Same((true, 5_000L), Wait(true, 5_000, false), "the router, when it comes"); Same((false, 20_000L), Wait(true, 99_000, false), "the router, when it doesn't");

Console.WriteLine(bad == 0 ? "all right" : $"{bad} wrong"); return bad == 0 ? 0 : 1;
