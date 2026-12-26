package cn.epicmc.foundry.api.mechanical;

import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.block.BlockInstance;

/** Opt in on placement and restoration. Read only local instance data here. */
public interface MechanicalDefinition extends BlockDefinition {
    MechanicalPart mechanicalPart(BlockInstance instance);
}
