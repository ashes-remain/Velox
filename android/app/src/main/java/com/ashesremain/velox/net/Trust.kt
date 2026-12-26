package com.ashesremain.velox.net

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.util.concurrent.ConcurrentHashMap

/** This phone's own key (v0.2.4): made once, kept in Android's key store, never leaves it. It proves "it's really me". */
object Keys {
    private const val ALIAS = "velox_id"
    private var priv: PrivateKey? = null
    val pub: ByteArray by lazy { make() }

    private fun make(): ByteArray {
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(ALIAS)) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
            priv = ks.getKey(ALIAS, null) as PrivateKey
            val raw = Crypto.raw(ks.getCertificate(ALIAS).publicKey)
            check(Crypto.verify(raw, ByteArray(8), signWith(priv!!, ByteArray(8)))) { "it doesn't sign" }
            return raw
        } catch (e: Throwable) { Dbg.log("keys", "Android's key store doesn't work here ($e): Velox keeps its key itself") }
        // A phone whose key store is broken: the key lives in Velox's own storage, which no other app can read.
        val pr = Core.ctx.prefs(); val kf = java.security.KeyFactory.getInstance("EC")
        val a = Crypto.un64(pr.getString("id_key", "") ?: ""); val b = Crypto.un64(pr.getString("id_pub", "") ?: "")
        if (a.isNotEmpty() && b.size == 64) { priv = kf.generatePrivate(java.security.spec.PKCS8EncodedKeySpec(a)); return b }
        val kp = Crypto.newPair(); priv = kp.private; val raw = Crypto.raw(kp.public)
        pr.edit().putString("id_key", Crypto.b64(kp.private.encoded)).putString("id_pub", Crypto.b64(raw)).apply()
        return raw
    }
    private fun signWith(k: PrivateKey, d: ByteArray) = Signature.getInstance("SHA256withECDSA").run { initSign(k); update(d); sign() }
    @Synchronized fun sign(d: ByteArray): ByteArray { pub; return signWith(priv!!, d) }
    /** Short enough for a QR code. */
    fun short(p: ByteArray) = Crypto.sha(p).take(8).joinToString("") { "%02x".format(it) }
}

/** One side of a meeting: this phone's key, a throwaway one, and a random number. */
class Meeting {
    val eph: KeyPair = Crypto.newPair()
    val side = Crypto.Side(Keys.pub, Crypto.raw(eph.public), Crypto.random(16))
}

/**
 * A new device asks first, once (v0.2.4). Until it's accepted, only name, icon and "nearby" are exchanged; after that it
 * may do everything, on every route, without another question. The one who starts something accepts by doing so. The key
 * is remembered with the device: somebody who copies a name or an ID is a stranger.
 */
object Trust {
    const val OLD = 30 * 86_400_000L
    /** What a device that isn't accepted may still say. */
    val FREE = setOf("ka", "ping", "pong", "name", "gate", "knock", "qr", "forgot", "forgot_a")
    /** An older Velox doesn't knock: these mean it wants something. */
    private val ASK = setOf("offer", "msg", "race_start", "p2p_create", "p2p_join", "lohs_create", "lohs_join", "hotspot_join", "route_join", "log_req", "resume_offer", "clean_slate", "apk_req")

    private fun prefs() = Core.ctx.prefs()
    private fun key(id: String) = "tr_$id"
    private fun rec(id: String) = try { JSONObject(prefs().getString(key(id), "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun save(id: String, s: String, pub: String) = prefs().edit().putString(key(id), JSONObject().put("s", s).put("pub", pub).put("at", now()).toString()).apply()
    fun accepted(p: Peer) = rec(p.id).optString("s") == "yes"
    fun blocked(p: Peer) = rec(p.id).optString("s") == "blocked"
    /** Accepted on both sides (v0.2.5.1): each has its own word. Asking only the other one let a test run into a wall. */
    fun isOpen(p: Peer) = p.control?.let { it.trusted && it.gate == "open" } ?: true
    /** What the device's row and its chat say about it: "" when it's accepted here. */
    fun state(p: Peer): String = if (idsOf(p).any { rec(it).optString("s").let { s -> s == "yes" || s == "blocked" } }) "" else "Not accepted yet"
    /** There's something to forget: a second "Forget" on the same device did nothing (seen 26 Dec). */
    fun something(p: Peer) = state(p).isEmpty() || p.events.value.isNotEmpty()
    /** The real IDs behind [p]: a device heard over Bluetooth only shows the first characters of its own (v0.2.5.1). */
    private fun idsOf(p: Peer): List<String> = if (!p.id.startsWith("bt-")) listOf(p.id) else p.id.removePrefix("bt-").let { b ->
        prefs().all.keys.filter { it.startsWith("tr_") && it.removePrefix("tr_").replace("-", "").startsWith(b) }.map { it.removePrefix("tr_") } }
    /** A speed test's data goes to accepted devices only (v0.2.5.1). [from]: who asks; an older Velox doesn't say. */
    fun mayTest(from: String): Boolean = (if (from.isNotEmpty()) rec(from).optString("s") == "yes"
        else Core.allPeers().any { accepted(it) && (it.version.isEmpty() || Logs.newerThan("0.2.5.1", it.version)) })
        .also { if (!it) Dbg.log("trust", "a speed test from a device that isn't accepted: refused") }

    /** Things this phone's user started lately: their devices aren't asked about here. */
    private val started = ConcurrentHashMap<String, Long>()
    private val notNow = ConcurrentHashMap<String, Long>()
    /** A key told by a QR code: that device has to have it. */
    private val expected = ConcurrentHashMap<String, String>()
    fun expect(id: String, short: String) { if (short.isNotEmpty()) expected[id] = short }

    /** At the update: whoever has a chat with something in it is known already. No row of questions on day one. */
    fun atStart() {
        kotlin.concurrent.thread(isDaemon = true, name = "velox-aes") { Thread.sleep(10_000); Dbg.log("keys", "AES-GCM: ${Crypto.speed().toInt()} MB/s on one core") }
        val pr = prefs(); if (pr.getBoolean("tr_ready", false)) return
        var n = 0
        for (p in Core.allPeers()) if (!p.id.startsWith("bt-") && !pr.contains(key(p.id)) && p.events.value.any { it is TransferEvent || it is TextEvent || it is ResultEvent }) { save(p.id, "yes", ""); n++ }
        pr.edit().putBoolean("tr_ready", true).apply()
        Routes.newCreds()
        Dbg.log("trust", "$n known device${if (n == 1) "" else "s"} accepted at the update; this phone's Wi-Fi Direct password is new")
    }

    /** The key belongs to the device that was accepted under this ID (or nobody was yet). */
    fun same(id: String, pub: ByteArray) = rec(id).optString("pub").let { it.isEmpty() || it == Crypto.b64(pub) }

    /** Who's calling? Sets what the connection may do. */
    fun judge(cc: ControlConn, p: Peer) {
        val r = rec(p.id); val s = r.optString("s"); val known = r.optString("pub"); val pub = cc.theirPub?.let { Crypto.b64(it) } ?: ""
        if (s == "blocked") { cc.close(); return }
        val want = expected[p.id]
        if (want != null && cc.theirPub != null && Keys.short(cc.theirPub!!) != want) { cc.fake = true; Dbg.log("trust", "${p.name} doesn't have the key from the QR code"); return }
        if (s != "yes") { if (started.containsKey(p.id)) allow(cc, p); return }
        if (known.isNotEmpty() && known != pub) { cc.fake = true; Dbg.log("trust", "${p.name} came with another key than the one accepted"); return }
        val days = (now() - r.optLong("at")) / 86_400_000L
        if (now() - r.optLong("at") > OLD && now() - (started[p.id] ?: 0L) > 600_000) { cc.oldDays = days.toInt(); return }
        save(p.id, "yes", pub); cc.trusted = true
    }

    private fun allow(cc: ControlConn, p: Peer) {
        save(p.id, "yes", cc.theirPub?.let { Crypto.b64(it) } ?: ""); cc.fake = false; cc.trusted = true
        if (cc.legacy) cc.gate = "open"
        cc.send(open(cc)); Core.opened(cc, p); Core.publish()
    }
    // ---- "this phone forgot you" (v0.2.5.1): both sides know the same, or one of them never asks again ----
    private fun owe(id: String) = "fgt_$id"
    /** It was forgotten here and doesn't know yet. */
    fun owes(id: String) = prefs().getBoolean(owe(id), false)
    fun paid(id: String) { if (owes(id)) prefs().edit().remove(owe(id)).apply() }
    /** On a new connection, before anything else is said. An older Velox wouldn't understand it. */
    fun settle(cc: ControlConn, p: Peer) {
        if (!owes(p.id) || cc.fake || cc.once || cc.theyOnce) return
        if (cc.legacy || Logs.newerThan("0.2.5.1", cc.hi?.optString("ver") ?: "")) { paid(p.id); return }
        cc.owing = true; cc.send(Proto.obj("t" to "forgot"))
    }
    /** [p] forgot this phone: it isn't accepted here any more either, and this phone knocks the next time. The chat stays. */
    fun onForgot(cc: ControlConn, p: Peer) {
        val was = cc.trusted && !cc.fake
        if (was) { cc.trusted = false; cc.upDone = false; cc.gate = ""; cc.knocked = false; dropped(p.id) }
        cc.send(Proto.obj("t" to "forgot_a"))
        if (!was) return
        if (p.activeRoute != null) kotlin.concurrent.thread(isDaemon = true) { try { PhoneSwitch.deactivate(p, say = false) } catch (_: Exception) {} }
        p.add(InfoEvent("${p.name} forgot this phone. One of you has to accept the other again", remote = true)); Core.publish()
    }
    fun dropped(id: String) { if (rec(id).optString("s") == "blocked") return; prefs().edit().remove(key(id)).apply(); started.remove(id); Dbg.log("trust", "${Core.peerFor(id).name} forgot this phone: it isn't accepted here any more either") }
    fun onForgotAnswer(cc: ControlConn, p: Peer) { cc.owing = false; cc.gate = ""; cc.knocked = false; paid(p.id); Dbg.log("trust", "${p.name} knows it was forgotten") }

    /** "You're accepted", with what only accepted devices are told about this phone. */
    fun open(cc: ControlConn) = Proto.obj("t" to "gate", "s" to "open", "about" to if (cc.legacy) null else Core.about())

    /** The user starts something with [p]: that's accepting it. */
    fun start(p: Peer) {
        if (blocked(p)) return
        started[p.id] = now()
        val cc = p.control
        if (cc == null || p.id.startsWith("bt-")) { if (!accepted(p) && !p.id.startsWith("bt-")) save(p.id, "yes", ""); return }
        if (!cc.trusted && !cc.fake) allow(cc, p)
    }

    /**
     * Before anything is asked of [p]: it has to have accepted this phone. Waits as long as [alive]; [say] gets the line
     * to show. True: go ahead (also when there's no connection at all: that's for the caller).
     */
    fun awaitOpen(p: Peer, what: String, alive: () -> Boolean = { true }, ms: Long = Long.MAX_VALUE, say: (String) -> Unit = {}): Boolean {
        if (blocked(p)) { say("You blocked ${p.name}"); return false }
        start(p)
        val until = if (ms == Long.MAX_VALUE) ms else now() + ms
        var asked = false
        while (alive() && now() < until) {
            val cc = p.control ?: return true
            if (cc.fake) {
                // Somebody with another key: first this phone's own user has to say yes.
                if (!asked) { asked = true; ask(p, cc) }
                if (question.value == null && notNow.containsKey(p.id)) return false
                say("${p.name} looks different: see the question"); Thread.sleep(400); continue
            }
            if (cc.gate == "open") return true
            if (cc.gate == "no") { cc.gate = ""; cc.knocked = false; return false }
            if (!cc.knocked) { cc.knocked = true; Dbg.log("trust", "knocking at ${p.name}: $what"); cc.send(Proto.obj("t" to "knock", "what" to what)) }
            if (cc.gate == "asked") say("Waiting for ${p.name} to accept" + (cc.met?.code?.let { " · code $it" } ?: ""))
            Thread.sleep(250)
        }
        return false
    }

    // ---------------- the question ----------------
    /** [kind]: new · old (after 30 days) · fake (another key). [answer]: "yes", "no" or "block". */
    class Question(val p: Peer, val name: String, val kind: String, val days: Int, val code: String, val answer: (String) -> Unit) {
        val id = java.util.UUID.randomUUID().toString().take(8)
        val title get() = when (kind) { "old" -> "$name is back after $days days"; "fake" -> "Is this really $name?"; else -> "$name wants to connect" }
        val text get() = when (kind) {
            "old" -> "Still okay?"
            "fake" -> "It looks like $name, but it isn't the one you accepted (its key is different). That's normal if Velox was installed again there." + codeText
            else -> "Once accepted, it can send you files and messages without asking again." + codeText
        }
        private val codeText get() = if (code.isEmpty()) "" else " The same code on both screens?"
    }
    val question = MutableStateFlow<Question?>(null)
    private val waiting = java.util.concurrent.ConcurrentLinkedQueue<Question>()

    @Synchronized private fun show(q: Question) {
        if (question.value?.p === q.p || waiting.any { it.p === q.p }) return
        if (question.value != null) { waiting += q; return }
        question.value = q; Alerts.trustAsk(q)
        Dbg.log("trust", "asked: ${q.title}")
    }
    fun tap(q: Question, a: String) {
        synchronized(this) { if (question.value !== q) return; question.value = null; Alerts.trustDone() }
        Dbg.log("trust", "${q.title}: $a")
        kotlin.concurrent.thread(isDaemon = true) {
            if (a == "no") notNow[q.p.id] = now() else notNow.remove(q.p.id)
            try { q.answer(a) } catch (e: Throwable) { Dbg.log("trust", e.toString()) }
            synchronized(this) { waiting.poll()?.let { show(it) } }
        }
    }
    fun tapById(id: String, a: String) { question.value?.takeIf { it.id == id }?.let { tap(it, a) } }

    private fun ask(p: Peer, cc: ControlConn) {
        val kind = if (cc.fake) "fake" else if (cc.oldDays > 0) "old" else "new"
        show(Question(p, p.name, kind, cc.oldDays, if (kind == "old") "" else cc.met?.code ?: "") { a ->
            when (a) {
                "yes" -> { expected.remove(p.id); allow(cc, p); p.control?.takeIf { it !== cc && !it.trusted }?.let { allow(it, p) } }
                "block" -> block(p)
                else -> cc.send(Proto.obj("t" to "gate", "s" to "no"))
            }
        })
        cc.send(Proto.obj("t" to "gate", "s" to "asked"))
    }

    fun onKnock(cc: ControlConn, p: Peer, j: JSONObject) {
        if (cc.trusted) { cc.send(open(cc)); return }
        Dbg.log("trust", "${p.name} knocks: ${j.optString("what")}")
        if (now() - (notNow[p.id] ?: 0L) < 600_000) { cc.send(Proto.obj("t" to "gate", "s" to "no")); return }
        ask(p, cc)
    }
    fun onGate(cc: ControlConn, p: Peer, j: JSONObject) {
        if (cc.owing) return        // said before it heard that it was forgotten
        cc.gate = j.optString("s"); j.optJSONObject("about")?.let { cc.about = it }
        Core.opened(cc, p)
    }
    /** Something from a device that isn't accepted. */
    fun refused(cc: ControlConn, p: Peer, t: String) {
        if (cc.legacy && t in ASK && now() - (notNow[p.id] ?: 0L) > 600_000) ask(p, cc)
        else if (cc.refusedSaid.add(t)) Dbg.log("trust", "${p.name} isn't accepted: \"$t\" ignored")
    }
    /** It scanned the code this phone is showing: that's accepting it. */
    fun onQr(cc: ControlConn, p: Peer, j: JSONObject) {
        val k = j.optString("k"); if (k.isEmpty() || k != QrPair.token || blocked(p)) return
        Dbg.log("trust", "${p.name} scanned this phone's code: accepted"); started[p.id] = now(); if (!cc.trusted) allow(cc, p)
    }

    // ---------------- taking it back ----------------
    fun block(p: Peer) {
        save(p.id, "blocked", rec(p.id).optString("pub")); p.control?.close(); lockOut(p, "blocked")
    }
    fun unblock(p: Peer) { prefs().edit().remove(key(p.id)).apply(); notNow.remove(p.id); Dbg.log("trust", "${p.name} unblocked"); Core.publish() }
    /** "Forget this device": chat, records, speeds, and that it was accepted. It asks again next time. */
    fun forget(p: Peer, after: () -> Unit = {}) = kotlin.concurrent.thread(isDaemon = true, name = "velox-forget") {
        try {
            val ids = idsOf(p).ifEmpty { listOf(p.id) }; val cc = p.control
            p.switching = "Forgetting…"; Core.publish()
            // The link between the two closes while they still listen to each other, then the other side is told (v0.2.5.1).
            lockOut(p, "forgotten")?.join(4_000)
            var told = false
            if (cc != null && cc.met != null && !cc.fake && !cc.isClosed && !Logs.newerThan("0.2.5.1", p.version)) {
                cc.owing = true; cc.send(Proto.obj("t" to "forgot"))
                val end = now() + 700; while (cc.owing && !cc.isClosed && now() < end) Thread.sleep(20)
                told = !cc.owing
            }
            for (id in ids) { started.remove(id); notNow.remove(id); expected.remove(id) }
            // Bluetooth only: the acceptance stands under the device's real ID.
            val e = prefs().edit(); for (id in ids) e.remove(key(id)); e.apply()
            Core.forget(p, keep = true)
            for (id in ids) if (!told && !id.startsWith("bt-")) prefs().edit().putBoolean(owe(id), true).apply() else paid(id)
        } catch (e: Throwable) { Dbg.log("trust", "forgetting ${p.name}: $e") }
        p.switching = ""; after(); Core.publish()
    }
    private fun lockOut(p: Peer, how: String): Thread? {
        Routes.newCreds()
        val t = if (p.activeRoute == null) null else kotlin.concurrent.thread(isDaemon = true) { try { if (p.plat == "windows") Core.sendAny(p, Proto.obj("t" to "route_close")) else PhoneSwitch.deactivate(p, say = false) } catch (_: Exception) {} }
        Dbg.log("trust", "${p.name} $how: this phone's Wi-Fi Direct gets a new name and password")
        Core.publish(); return t
    }

    // ---------------- over Bluetooth ----------------
    /** The other device proved its key over Bluetooth: "open", "asked" or "no"; [later] hears the answer to a question. */
    fun overBluetooth(id: String, name: String, plat: String, pub: ByteArray, code: String, later: (String) -> Unit): String {
        val p = Core.peerFor(id); if (name.isNotEmpty()) p.name = name; if (plat.isNotEmpty()) p.plat = plat
        val r = rec(id); val k = Crypto.b64(pub); val known = r.optString("pub")
        if (r.optString("s") == "blocked") return "no"
        val fresh = now() - r.optLong("at") < OLD
        if (r.optString("s") == "yes" && (known.isEmpty() || known == k) && fresh) { save(id, "yes", k); return "open" }
        if (r.optString("s") != "yes" && now() - (started[id] ?: 0L) < 600_000) { save(id, "yes", k); return "open" }
        if (now() - (notNow[id] ?: 0L) < 600_000) return "no"
        val kind = if (r.optString("s") != "yes") "new" else if (known.isNotEmpty() && known != k) "fake" else "old"
        show(Question(p, p.name, kind, ((now() - r.optLong("at")) / 86_400_000L).toInt(), if (kind == "old") "" else code) { a ->
            when (a) { "yes" -> { save(id, "yes", k); later("open") }; "block" -> { block(p); later("no") }; else -> later("no") }
        })
        return "asked"
    }
    /** This phone called over Bluetooth: is it who it was before? Null: fine (and remembered); else what's wrong. */
    fun calling(id: String, name: String, pub: ByteArray): String? {
        val r = rec(id); val k = Crypto.b64(pub); val known = r.optString("pub")
        if (r.optString("s") == "blocked") return "you blocked $name"
        if (expected[id]?.let { it != Keys.short(pub) } == true || r.optString("s") == "yes" && known.isNotEmpty() && known != k) {
            var a = ""; val f = java.util.concurrent.CountDownLatch(1)
            show(Question(Core.peerFor(id), name, "fake", 0, "") { x -> a = x; if (x == "yes") { expected.remove(id); save(id, "yes", k) } else if (x == "block") block(Core.peerFor(id)); f.countDown() })
            f.await(120, java.util.concurrent.TimeUnit.SECONDS)
            return if (a == "yes") null else "it looks like $name, but it isn't the one you accepted"
        }
        started[id] = now(); save(id, "yes", k); return null
    }
}
