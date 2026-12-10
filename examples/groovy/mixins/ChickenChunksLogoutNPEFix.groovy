// ChickenChunks 1.12.2 玩家退出集成服务端时崩溃修复（Groovy Mixin）
//
// 放置位置：<游戏目录>/groovy/mixins/ChickenChunksLogoutNPEFix.groovy
// 修改后需要重启游戏（Mixin 在类转换阶段生效，不能热重载）。
// 依赖：GroovyMixin + GroovyScript 1.4.3+ + MixinBooter 10.7+
//
// ---------------------------------------------------------------------------
// 症状（取自崩溃日志）：
//   java.lang.NullPointerException: Cannot invoke "MinecraftServer.func_184103_al()"
//     because the return value of "codechicken.lib.util.ServerUtils.mc()" is null
//     at codechicken.lib.util.ServerUtils.getPlayer(ServerUtils.java:29)
//     at codechicken.lib.util.ServerUtils.isPlayerOP(ServerUtils.java:74)
//     at codechicken.chunkloader.manager.ChunkLoaderManager.allowOffline(ChunkLoaderManager.java:578)
//     at codechicken.chunkloader.manager.OrganiserStorage$SavedData.onPlayerLogout
//     ... IntegratedServer.tick -> 服务端 tick 循环崩溃
//
// 根因：
//   玩家退出时 Forge 触发 PlayerLoggedOutEvent，ChickenChunks 的
//   OrganiserStorage.onPlayerLogout 会调用 ChunkLoaderManager.allowOffline(name)，
//   其内部在配置没有该玩家条目时调用 ServerUtils.isPlayerOP(name)，
//   而 CodeChickenLib 的 ServerUtils.mc() = FMLCommonHandler.instance()
//       .getMinecraftServerInstance()
//   在集成服务端退出这个时机会返回 null，于是链式调用 mc().getPlayerList() NPE，
//   直接打断 IntegratedServer 的 tick 循环。
//
// 修复：
//   在 allowOffline(String) 的 HEAD 注入。若 ServerUtils.mc() == null，
//   说明当前拿不到有效服务端（退出风暴中），此时直接返回 false：
//   "不允许该玩家离线加载区块"。这是一个安全的降级——只是让这次登出事件
//   少做一次 OP 判定，不影响在线时的任何加载行为，也不碰世界数据。
//   服务端有效时完全不干预原逻辑。
// ---------------------------------------------------------------------------

import codechicken.chunkloader.manager.ChunkLoaderManager
import codechicken.lib.util.ServerUtils

import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable

@Mixin(ChunkLoaderManager.class)
abstract class ChickenChunksLogoutNPEFix {

    @Inject(method = "allowOffline", at = @At("HEAD"), cancellable = true)
    private static void gmix$safeAllowOffline(String playerName,
                                              CallbackInfoReturnable<Boolean> cir) {
        // 服务端句柄为空 => 正处于集成服务端登出/关闭阶段，放弃 OP 判定
        if (ServerUtils.mc() == null) {
            cir.setReturnValue(false)
        }
    }
}
