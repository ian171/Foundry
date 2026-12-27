# Loaded block identity

Call FoundryAPI.getBlockIdentity(location) on the owning region to read the definition key and instance UUID together. Use FoundryAPI.getLoadedBlocks(worldId, chunkX, chunkZ) on that region after chunk restoration for an immutable, unordered snapshot of the live chunk index. Both APIs include passive blocks and machines. Neither loads terrain or reads storage.

An empty result can mean an unloaded chunk or a pending definition. Recheck the identity and carrier before changing the world, particularly after scheduling work or replacing a block. Snapshots contain only world UUID, block coordinates, instance UUID and definition key. Existing getBlockId callers need no changes.
