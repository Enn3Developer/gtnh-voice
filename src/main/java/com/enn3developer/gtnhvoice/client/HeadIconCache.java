package com.enn3developer.gtnhvoice.client;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.util.ResourceLocation;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture.Type;

/** Per-UUID cache of resolved skin textures for out-of-range speakers on the HUD. */
public final class HeadIconCache {

    private static final HeadIconCache INSTANCE = new HeadIconCache();

    private final ConcurrentHashMap<UUID, ResourceLocation> resolved = new ConcurrentHashMap<>();
    private final Set<UUID> requested = ConcurrentHashMap.newKeySet();

    private HeadIconCache() {}

    public static HeadIconCache getInstance() {
        return INSTANCE;
    }

    public ResourceLocation get(UUID uuid, String name) {
        ResourceLocation cached = resolved.get(uuid);
        if (cached != null) return cached;
        if (!requested.add(uuid)) return null;

        GtnhVoice.LOG.debug("Head icon: triggered skin load for {} ({})", uuid, name);

        GameProfile profile = new GameProfile(uuid, name);
        SkinManager skinManager = Minecraft.getMinecraft()
            .func_152342_ad();
        skinManager.func_152790_a(profile, (skinPart, skinLoc) -> {
            if (skinPart != Type.SKIN) return;
            resolved.put(uuid, skinLoc);
            GtnhVoice.LOG.debug("Head icon: cached skin for {} ({}) -> {}", uuid, name, skinLoc);
        }, true);

        return null;
    }

    public void evict(UUID uuid) {
        resolved.remove(uuid);
        requested.remove(uuid);
    }

    public void clearAll() {
        resolved.clear();
        requested.clear();
    }
}
