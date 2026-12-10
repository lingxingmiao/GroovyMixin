# Verification harness

These programs exist to prove the two claims the mod depends on, without booting
Minecraft. Both were used to validate the implementation and are kept so the
behaviour can be re-checked after any change.

## 1. Compilation produces a valid mixin

`Harness.java` compiles a script exactly as the mod does and prints the structural
facts that decide whether Mixin will accept the result.

```
package=gmix.scripts.multiblockmergefix classes=1
    @Mixin present=true
    invokedynamic sites=0
    methods=<init>()V, getReferenceCoord()Lnet/minecraft/util/math/BlockPos;, ...
```

`invokedynamic sites=0` is the important line: any surviving dynamic call site
means the mixin would load and then fail at runtime.

## 2. Mixin actually applies it

`control/MixinApplyHarness.java` runs the real Mixin engine. It first applies a
plain-Java control mixin, then a script-generated one, so a failure can be
attributed to either our pipeline or the test setup.

```
Mixing ControlMixin from control.mixins.json into com.fengmang.gmix.target.TestTarget
RESULT: TRANSFORMED - mixin applied
```

`control/RealTargetHarness.java` does the same against the class a pack actually
cares about — NuclearCraft's `Multiblock`:

```
Mixing MultiblockMergeFix from nco.mixins.json into nc.multiblock.Multiblock
transformed bytes=30808
handler methods injected=true
accessor merged=true
RESULT: TRANSFORMED - script mixin applied to real target
```

## Running them

`run_apply.ps1` and `run_script.ps1` assemble the 1.12.2 runtime classpath and run
the harnesses on JDK 8.

Notes on the environment they need:

- **Mixin must be the MixinBooter copy, not a modern one.** Newer Mixin builds
  require Java 25 bytecode and will not load on the JDK 8 a 1.12.2 game runs on.
- **`Launch.classLoader` and `Launch.blackboard` must be set** before
  `MixinBootstrap.init()`, otherwise Mixin's LaunchWrapper service refuses to
  start.
- **The environment must be advanced to the DEFAULT phase**, or Mixin prepares
  configurations but never applies them — which looks exactly like a broken mixin.
- **Test targets live outside the mixin package**, because Mixin forbids
  referencing a class inside a declared mixin package.

These are all harness concerns, not mod concerns; the mod runs inside a real
launch where the framework has already done this.
