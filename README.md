# Groovy Mixin

Write real Mixin classes in Groovy scripts, target them at Minecraft or any mod
class, and have them applied during game initialisation — no recompiling a mod,
no build step, just a `.groovy` file.

```groovy
@Mixin(Multiblock.class)
abstract class MultiblockMergeFix {

    @Accessor("referenceCoord")
    abstract BlockPos getReferenceCoord()

    @Inject(method = "shouldConsume", at = @At(value = "NEW",
            target = "java/lang/IllegalArgumentException", ordinal = 1),
            cancellable = true)
    protected void preventMergeCrash(Multiblock other, CallbackInfoReturnable<Boolean> cir) {
        // ...
    }
}
```

## Why this is not trivial

Groovy compiles to bytecode that Mixin flatly rejects. Three problems have to be
solved before a script class can be a mixin, and each one is invisible until the
game crashes at runtime:

| Problem | What breaks | How it is solved |
| --- | --- | --- |
| Groovy classes `implement GroovyObject` | Mixin refuses to merge the class | The interface and all meta-class members are stripped |
| Constructors wire up `metaClass` | `NoSuchMethodError` when the target loads | Constructors are rewritten to a plain `super()` |
| Dynamic dispatch emits `invokedynamic` | `NoClassDefFoundError` when the injected method runs | `@CompileStatic` is forced, and cast call sites become `CHECKCAST` |
| Debug info names locals in readable form | `ClassMetadataNotFoundException` during apply | Debug info is stripped; Mixin recomputes frames anyway |

There is a fourth, subtler trap: **the target class must not be loaded at compile
time**. Resolving `Multiblock.class` normally would define the class, and Mixin
can no longer transform a class that already exists — the mixin would apply and
silently do nothing. So compilation runs against private copies of the game and
mod classes in an isolated loader, which leaves the real ones untouched.

## Install

1. Minecraft Forge 1.12.2
2. [MixinBooter](https://github.com/CleanroomMC/MixinBooter) 10.7+
3. [GroovyScript](https://github.com/CleanroomMC/GroovyScript) 1.4.3+ (supplies the Groovy runtime)
4. This mod

## Usage

Put mixin scripts in either location, relative to the game directory:

- `groovy/mixins/` — dedicated mixin scripts
- `groovy/preInit/` — scripts that must run before the game settles

A script is picked up when it contains a `@Mixin` annotation. Scripts without one
are left entirely to GroovyScript, so normal recipe scripts are unaffected.

Each script is compiled into its own mixin config, named after the script's path.
Nothing needs to be registered by hand.

### What you can write

Ordinary Groovy, with two conveniences:

- `@CompileStatic` is added automatically — you do not have to write it.
- A package declaration is added automatically if you do not provide one.

You may still declare your own package; the config then uses that package and the
script's classes must live in it.

### Limitations worth knowing

- **Static dispatch only.** Dynamically-typed shortcuts that cannot be reduced to
  a direct call are rejected at load time with a message naming the method, rather
  than producing a mixin that crashes later. Declare types when in doubt.
- **Scripts are compiled once, at launch.** Mixins are baked into class
  transformation, so editing a mixin script needs a restart. This is a Mixin
  constraint, not a choice.
- **Mixin config JSON is generated.** To set config-level options such as
  `priority` or a config plugin, the generated file lives in
  `config/groovymixin/classes/` and is rewritten on every launch.

## Unlocking the GroovyScript sandbox

GroovyScript sandboxes scripts: it bans packages, classes and methods, honours an
`@GroovyBlacklist` annotation on ~280 members, and confines file access to the
game directory. This mod can lift all of that **except running system commands**.

```groovy
unlockSandbox()
```

Restart is required. A script runs long after the point where the restrictions
could be lifted, so the call records a request and it takes effect next launch.

### What is unlocked

| Restriction | Effect |
| --- | --- |
| Banned packages / classes / methods | cleared |
| `@GroovyBlacklist` on members | stops blocking |
| File paths outside the game directory | allowed |
| `File.canExecute()` always `false` | reports the real answer |

### What stays blocked, deliberately

`System.exit`, `System.gc`, `System.setSecurityManager`, `String.execute` and
`ProcessGroovyMethods.execute` — i.e. running system commands. These are
re-applied after the unlock rather than merely left alone, so the guarantee does
not depend on what another mod did first.

Deleting `config/groovymixin/unlock_sandbox.txt` restores the sandbox.

### Why it is opt-in

The sandbox exists so that a script from a downloaded pack cannot rewrite the
user's disk or reach into the JVM. Making that the default would silently break
the boundary every pack author already relies on, so it has to be asked for. When
no request exists, the unlock mixins are refused by a config plugin and the targets
are left byte-for-byte untouched.

### How it is implemented

Clearing the collections handles the banned lists, but two things need more:

- **The annotation** is checked inline rather than looked up, and Groovy caches it
  per class in a table that cannot be invalidated reliably from outside. The way
  through is `CachedMethod.isStatic()`: making an instance method report as static
  sends the annotation lookup to the static table, where it finds nothing.
- **`GroovyFile`** funnels every operation through `isPathAccessible`, so one
  injection opens all file access.

The config plugin is deliberately self-contained and references nothing but the
JDK and the Mixin API. MixinBooter loads config plugins through an isolated loader
where this mod's other classes are not always visible; an earlier version that
called into them failed to link, and Mixin dropped the whole config — reported
only as `Prepared 0 mixins`, with no hint of why.

## Production vs. development

Scripts use readable names (`shouldConsume`, `referenceCoord`) everywhere.

On a **production client** those members are `func_...` / `field_...`, so a refmap
is generated automatically from the SRG table shipped with GroovyScript. Mod
classes such as `nc.multiblock.Multiblock` are *not* obfuscated and are therefore
never remapped — renaming those would break names that are already correct.

In a **development environment** names are already readable, so no refmap is
emitted.

## Migrating a real mod to a script

The bundled example is a complete port of
[ncomultiblockfix](https://github.com/lingxingmiao/ncomultiblockfix), which fixes a
NuclearCraft crash where two multiblocks end up with the same reference
coordinate. See `examples/groovy/mixins/MultiblockMergeFix.groovy`.

The Java original consists of a `@Mod` class, an accessor interface and a mixin.
In script form it collapses to a single file:

| Java original | Script version |
| --- | --- |
| `NCOMultiblockFix.java` (`@Mod`, preInit log) | deleted — nothing to initialise |
| `MultiblockAccessor.java` (`@Mixin` + `@Accessor`) | merged into the same class |
| `MultiblockMixin.java` (`@Inject`) | the same class |
| `mixins.ncomultiblockfix.json` | generated automatically |

To port your own mixin, copy the mixin class body into a `.groovy` file, drop the
accessor interface by putting the `@Accessor` methods on the same class, and cast
`this` through `(Object)` when calling them:

```groovy
Multiblock self = (Multiblock) (Object) this
BlockPos mine = ((YourMixin) (Object) self).getReferenceCoord()
```

## Verified behaviour

The pipeline is tested against the real Mixin engine, not just by inspection:

```
Mixing MultiblockMergeFix from nco.mixins.json into nc.multiblock.Multiblock
handler methods injected=true
accessor merged=true
RESULT: TRANSFORMED - script mixin applied to real target
```

See `harness/` for the verification programs used.

## License

GNU Lesser General Public License v3.0 — the same license as GroovyScript, which
this mod is built to extend. See `LICENSE`.

Because the scripts are compiled against GroovyScript's bundled Groovy runtime
and the sandbox being unlocked belongs to GroovyScript, distributing this mod
alongside GroovyScript is the intended pairing.

## Known difference between GroovyScript builds

This matters if you use HTTP from scripts. There are two kinds of GroovyScript
build in the wild:

| Build | `java.net`, `java.io`, `java.nio.file` bans | HTTP works without unlocking? |
| --- | --- | --- |
| Upstream (official) | Active | **No** — blocked at compile time |
| Stripped (bans commented out) | Absent | Yes |

Upstream `GroovySecurityManager.initDefaults()` bans those packages, so
`new URL(...)` is refused while the sandbox is locked. On such a build, HTTP
requires `unlockSandbox()` exactly like any other restricted API. On a build where
the bans have been commented out, HTTP already works and the unlock is only needed
for file access outside the game directory.

Both cases are handled the same way here: call `unlockSandbox()`, and every ban
that is present is lifted while system command execution stays blocked.

## Output and diagnostics

Generated classes, configs and refmaps go to
`config/groovymixin/classes/`. That directory is cleaned on every launch so
a deleted script cannot leave a stale mixin behind.

Logs appear under the `GroovyMixin` logger. When a script fails, the reason
is reported at load time — a compile error, a rejected dynamic call, or a mixin
that could not be applied — rather than surfacing later as "the game just did not
change".
