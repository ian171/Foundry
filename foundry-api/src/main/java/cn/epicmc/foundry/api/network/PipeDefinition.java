package cn.epicmc.foundry.api.network;

import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.block.BlockInstance;

/** Called on placement and restore, on the owning region. */
public interface PipeDefinition extends BlockDefinition {
    Pipe pipe(BlockInstance instance);
}
