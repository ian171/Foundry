package cn.epicmc.foundry.api.block;

import org.bukkit.NamespacedKey;
import java.util.UUID;

/** Immutable observation of a loaded block. Recheck before acting on a retained identity. */
public record BlockIdentity(UUID world, int x, int y, int z, UUID instanceId, NamespacedKey definitionId) {}
