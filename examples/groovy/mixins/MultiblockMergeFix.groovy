// NuclearCraft multiblock merge-crash fix, as a Groovy mixin script.
//
// Ported from https://github.com/lingxingmiao/ncomultiblockfix
//
// The Java original was three files: a @Mod class, a @Mixin/@Accessor interface,
// and a @Mixin/@Inject class. In script form it is one file, because there is
// nothing to initialise and the accessor can live on the mixin itself.
//
// Drop this in <game>/groovy/mixins/ and restart.
//
// Root cause this fixes: when two adjacent NuclearCraft multiblocks of the same
// type end up with the same reference coordinate, shouldConsume() audits both
// sides, finds every part still valid, and throws IllegalArgumentException on
// the retry - crashing the game and corrupting the save.
//
// The fix intercepts that throw. Clearing one side's reference coordinate makes
// _shouldConsume() treat it as "consume for free", so the merge proceeds as a
// normal assimilate instead of crashing.

import nc.multiblock.Multiblock
import net.minecraft.util.math.BlockPos

import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.gen.Accessor
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable

@Mixin(Multiblock.class)
abstract class MultiblockMergeFix {

    // Accessors give the mixin access to NuclearCraft's private referenceCoord
    // without an access transformer.
    @Accessor("referenceCoord")
    abstract BlockPos getReferenceCoord()

    @Accessor("referenceCoord")
    abstract void setReferenceCoord(BlockPos pos)

    // ordinal = 1 targets the second IllegalArgumentException, which is the
    // retry branch that crashes. The first one is a legitimate precondition.
    @Inject(
            method = "shouldConsume",
            at = @At(value = "NEW", target = "java/lang/IllegalArgumentException", ordinal = 1),
            cancellable = true)
    protected void preventMergeCrash(Multiblock other, CallbackInfoReturnable<Boolean> cir) {
        Multiblock self = (Multiblock) (Object) this

        // Cast through the mixin type to reach the accessors. This is how a mixin
        // calls its own members on a target instance.
        BlockPos mine = ((MultiblockMergeFix) (Object) self).getReferenceCoord()
        BlockPos theirs = ((MultiblockMergeFix) (Object) other).getReferenceCoord()

        // One side already forfeited its coordinate: that side loses.
        if (mine == null || theirs == null) {
            if (theirs == null && mine != null) {
                cir.setReturnValue(false)
            } else {
                ((MultiblockMergeFix) (Object) other).setReferenceCoord(null)
                cir.setReturnValue(true)
            }
            return
        }

        // Otherwise the higher coordinate forfeits, which is deterministic and
        // avoids both sides trying to consume each other.
        int cmp = mine.compareTo(theirs)
        if (cmp <= 0) {
            ((MultiblockMergeFix) (Object) other).setReferenceCoord(null)
            cir.setReturnValue(true)
        } else {
            ((MultiblockMergeFix) (Object) self).setReferenceCoord(null)
            cir.setReturnValue(false)
        }
    }
}
