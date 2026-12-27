package tech.gulp.lavavisual.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import tech.gulp.lavavisual.effects.SkinParts;

// Gives the mod the skin-parts byte of any player.
@Mixin(Avatar.class)
public abstract class AvatarMixin implements SkinParts {
    @Shadow protected static EntityDataAccessor<Byte> DATA_PLAYER_MODE_CUSTOMISATION;

    @Override public int lavavisual$skinParts() {
        try {
            Byte parts = ((Avatar) (Object) this).getEntityData().get(DATA_PLAYER_MODE_CUSTOMISATION);
            return parts == null ? 0 : parts & 0xFF;
        } catch (RuntimeException error) {
            return 0;
        }
    }
}
