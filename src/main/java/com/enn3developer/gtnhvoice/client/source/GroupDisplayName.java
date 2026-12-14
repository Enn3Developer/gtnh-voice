package com.enn3developer.gtnhvoice.client.source;

import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.StatCollector;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/**
 * Localized voice group display name, formatted from an {@link IChatComponent} JSON payload
 * with automatic fallback to the plain display name and lock-free steady-state reads.
 */
public final class GroupDisplayName {

    private static final long PARSE_FAILURE_LOG_THROTTLE_MILLIS = 5000;
    private static final AtomicLong lastParseFailureLogMillis = new AtomicLong();

    private final String plain;
    private final @Nullable IChatComponent component;

    private volatile String formatted;
    private volatile long formattedFor = Long.MIN_VALUE;

    private GroupDisplayName(@NotNull String plain, @Nullable IChatComponent component) {
        this.plain = plain;
        this.component = component;
    }

    public static @NotNull GroupDisplayName of(@NotNull String displayName, @Nullable String componentJson) {
        if (componentJson == null) return new GroupDisplayName(displayName, null);

        try {
            return new GroupDisplayName(displayName, IChatComponent.Serializer.func_150699_a(componentJson));
        } catch (RuntimeException e) {
            if (LogThrottle.shouldLog(lastParseFailureLogMillis, PARSE_FAILURE_LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn(
                    "Showing voice group '{}' by its plain name: its display component does not parse",
                    displayName,
                    e);
            }
            return new GroupDisplayName(displayName, null);
        }
    }

    public @NotNull String text() {
        if (component == null) return plain;

        long language = StatCollector.getLastTranslationUpdateTimeInMilliseconds();
        String cached = formatted;
        if (cached != null && formattedFor == language) return cached;

        synchronized (this) {
            if (formatted == null || formattedFor != language) {
                formatted = format(component);
                formattedFor = language;
            }
            return formatted;
        }
    }

    private String format(IChatComponent component) {
        try {
            if (component instanceof ChatComponentTranslation translation
                && !StatCollector.canTranslate(translation.getKey())) return plain;
            return component.getUnformattedText();
        } catch (RuntimeException e) {
            return plain;
        }
    }

    @Override
    public String toString() {
        return text();
    }
}
