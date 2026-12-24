package com.limelight;

import android.content.Context;
import android.util.AtomicFile;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Only authenticated host IDs may select a saved tunnel. No keys in backups or logs. */
final class OrbitDirectProfiles {
    private static OrbitDirectProfiles instance;
    private final AtomicFile file, legacy;
    private final Map<String, String> keys = new HashMap<>();
    private String unbound;
    private boolean unreadable;

    static synchronized OrbitDirectProfiles get(Context context) {
        File directory = context.getNoBackupFilesDir();
        if (instance == null || !directory.equals(instance.file.getBaseFile().getParentFile())) {
            instance = new OrbitDirectProfiles(directory);
        }
        return instance;
    }

    OrbitDirectProfiles(File directory) {
        file = new AtomicFile(new File(directory, "direct-v2"));
        legacy = new AtomicFile(new File(directory, "direct-v1"));
        try {
            keys.putAll(read());
        } catch (IOException error) {
            // Fail closed. A failed read must never turn a later scan into a
            // destructive overwrite of all previously paired machines.
            unreadable = true;
        }
        try (DataInputStream input = new DataInputStream(legacy.openRead())) {
            String key = input.readUTF();
            if (valid(key) && input.read() == -1 && !keys.containsValue(key)) unbound = key;
        } catch (FileNotFoundException absent) {
            // No old network to verify.
        } catch (IOException error) {
            unreadable = true;
        }
    }

    static boolean valid(String key) {
        return key != null && key.matches("[A-F0-9]{64}");
    }

    private Map<String, String> read() throws IOException {
        Map<String, String> result = new HashMap<>();
        try (DataInputStream input = new DataInputStream(file.openRead())) {
            int count = input.readInt();
            if (count < 0) throw new IOException("Invalid direct profile count");
            for (int i = 0; i < count; i++) {
                String uuid = input.readUTF();
                String key = input.readUTF();
                if (uuid.isEmpty() || !valid(key) || result.containsValue(key) || result.containsKey(uuid)) {
                    throw new IOException("Invalid direct profile");
                }
                result.put(uuid, key);
            }
            if (input.read() != -1) throw new IOException("Unexpected direct profile data");
        } catch (FileNotFoundException absent) {
            if (file.getBaseFile().exists()) throw absent;
        }
        return result;
    }

    synchronized String keyFor(String uuid) {
        return keys.get(uuid);
    }

    synchronized String ownerOf(String key) {
        for (Map.Entry<String, String> entry : keys.entrySet()) {
            if (entry.getValue().equals(key)) return entry.getKey();
        }
        return null;
    }

    // An old key is only available to explicit identity verification in the
    // management dialog. Never try it against a selected host or recovery service.
    synchronized String managedKey(String current) {
        if (current != null) return current.equals(unbound) || keys.containsValue(current) ? current : null;
        if (unbound != null) return unbound;
        return keys.size() == 1 ? keys.values().iterator().next() : null;
    }

    synchronized boolean hasAny() {
        return unreadable || unbound != null || !keys.isEmpty();
    }

    synchronized boolean bind(String uuid, String key) throws IOException {
        if (uuid == null || uuid.isEmpty() || !valid(key)) return false;
        if (key.equals(keys.get(uuid))) return true;
        if (keys.containsValue(key)) return false;
        Map<String, String> updated = new HashMap<>(keys);
        updated.put(uuid, key);
        write(updated);
        if (key.equals(unbound)) {
            legacy.delete();
            unbound = null;
        }
        return true;
    }

    synchronized void remove(String uuid) throws IOException {
        if (unreadable) throw new IOException("Unreadable direct profiles");
        if (!keys.containsKey(uuid)) return;
        Map<String, String> updated = new HashMap<>(keys);
        updated.remove(uuid);
        write(updated);
    }

    synchronized boolean clear() {
        legacy.delete();
        file.delete();
        unbound = null;
        keys.clear();
        unreadable = legacy.getBaseFile().exists() || file.getBaseFile().exists();
        return !unreadable;
    }

    private void write(Map<String, String> updated) throws IOException {
        if (unreadable) throw new IOException("Unreadable direct profiles");
        FileOutputStream stream = file.startWrite();
        try {
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(updated.size());
            for (Map.Entry<String, String> entry : updated.entrySet()) {
                out.writeUTF(entry.getKey());
                out.writeUTF(entry.getValue());
            }
            out.flush();
            file.finishWrite(stream);
        } catch (IOException error) {
            file.failWrite(stream);
            throw error;
        }
        // Android AtomicFile.finishWrite() reports a failed rename only in
        // logcat. Confirm persistence before replacing the in-memory bindings.
        if (!updated.equals(read())) throw new IOException("Failed to commit direct profiles");
        keys.clear();
        keys.putAll(updated);
    }
}
