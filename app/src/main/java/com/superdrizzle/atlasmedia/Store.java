package com.superdrizzle.atlasmedia;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Settings + saved shares. Passwords/API keys encrypted with an AndroidKeyStore AES-GCM key. */
public final class Store {
    private final SharedPreferences prefs;

    public Store(Context c) { prefs = c.getSharedPreferences("atlas_media", Context.MODE_PRIVATE); }

    // ---- settings ----
    public boolean adultEnabled() { return prefs.getBoolean("adult", false); }
    public void setAdultEnabled(boolean v) { prefs.edit().putBoolean("adult", v).apply(); }
    public String adultPin() { return decrypt(prefs.getString("adult_pin", "")); }
    public void setAdultPin(String pin) { prefs.edit().putString("adult_pin", encrypt(pin)).apply(); }
    public String sort() { return prefs.getString("sort", "Name"); }
    public void setSort(String s) { prefs.edit().putString("sort", s).apply(); }
    public boolean metadataEnabled() { return prefs.getBoolean("metadata", true); }
    public void setMetadataEnabled(boolean v) { prefs.edit().putBoolean("metadata", v).apply(); }
    /** Save metadata/posters/art as sidecars in the content folder on the
     *  SMB share (default on). Off = session memory only; nothing is
     *  cached on the device either way. */
    public boolean saveToShare() { return prefs.getBoolean("save_to_share", true); }
    public void setSaveToShare(boolean v) { prefs.edit().putBoolean("save_to_share", v).apply(); }

    public Meta.Keys keys() {
        Meta.Keys k = new Meta.Keys();
        k.tmdb = decrypt(prefs.getString("key_tmdb", ""));
        k.omdb = decrypt(prefs.getString("key_omdb", ""));
        k.theporndb = decrypt(prefs.getString("key_tpdb", ""));
        k.stashdb = decrypt(prefs.getString("key_stashdb", ""));
        return k;
    }
    public void setKeys(Meta.Keys k) {
        prefs.edit()
                .putString("key_tmdb", encrypt(k.tmdb))
                .putString("key_omdb", encrypt(k.omdb))
                .putString("key_tpdb", encrypt(k.theporndb))
                .putString("key_stashdb", encrypt(k.stashdb))
                .commit(); // synchronous: keys survive restart/update/kill
    }

    // ---- saved shares (most recent first) ----
    public List<Smb.Creds> shares() {
        List<Smb.Creds> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("shares", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Smb.Creds c = new Smb.Creds();
                c.host = o.optString("host"); c.share = o.optString("share");
                c.user = o.optString("user"); c.domain = o.optString("domain");
                c.pass = decrypt(o.optString("pass"));
                c.guest = o.optBoolean("guest");
                out.add(c);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void saveShare(Smb.Creds c) {
        List<Smb.Creds> all = shares();
        all.removeIf(x -> x.host.equals(c.host) && x.share.equals(c.share) && x.user.equals(c.user));
        all.add(0, c);
        while (all.size() > 8) all.remove(all.size() - 1);
        try {
            JSONArray a = new JSONArray();
            for (Smb.Creds x : all) {
                JSONObject o = new JSONObject();
                o.put("host", x.host); o.put("share", x.share); o.put("user", x.user);
                o.put("domain", x.domain); o.put("pass", encrypt(x.pass)); o.put("guest", x.guest);
                a.put(o);
            }
            prefs.edit().putString("shares", a.toString()).putBoolean("logged_in", true).commit();
        } catch (Exception ignored) {}
    }

    public void forgetShares() { prefs.edit().remove("shares").putBoolean("logged_in", false).commit(); }

    /** Persistent login: once connected, stay logged in across restart/update.
     *  Migration: shares saved by v1.0.1 (no flag yet) count as logged in. */
    public boolean loggedIn() {
        if (prefs.contains("logged_in")) return prefs.getBoolean("logged_in", false);
        return !shares().isEmpty();
    }
    public void setLoggedIn(boolean v) { prefs.edit().putBoolean("logged_in", v).commit(); }
    /** Log out: stop auto-connecting (saved share stays prefilled for next login). */
    public void logout() { setLoggedIn(false); }

    // Resume positions are metadata: they live in the sidecar JSON beside
    // the content on the share (see ShareMeta), never in device preferences.

    // ---- media scan resume state (queue + counters; metadata itself is
    // on the share as sidecars, this only lets a scan resume) ----
    public String scanState() { return prefs.getString("scan_state", ""); }
    public void setScanState(String json) {
        prefs.edit().putString("scan_state", json == null ? "" : json).commit();
    }
    public void clearScanState() { prefs.edit().remove("scan_state").commit(); }

    // ---- AES-GCM via AndroidKeyStore ----
    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias("atlas_media_key")) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry("atlas_media_key", null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder("atlas_media_key",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }

    String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(stored, Base64.NO_WRAP);
            byte[] iv = new byte[12];
            System.arraycopy(all, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
}
