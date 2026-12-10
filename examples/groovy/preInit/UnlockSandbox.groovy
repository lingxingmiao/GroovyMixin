// Optional: unlock GroovyScript's sandbox.
//
// Put this in <game>/groovy/preInit/ or <game>/groovy/postInit/ and restart.
//
// The call records a request on disk; the sandbox restrictions can only be lifted
// before any class is transformed, so a request made from a script always takes
// effect from the NEXT launch. That is a real constraint of how the sandbox is
// enforced, not a limitation that could be engineered away.
//
// Once unlocked:
//   - banned packages, classes and methods are cleared
//   - @GroovyBlacklist stops blocking members (about 280 of them)
//   - file access is no longer confined to the game directory
//
// Still blocked on purpose, because these are system command execution:
//   System.exit, System.gc, System.setSecurityManager,
//   String.execute, ProcessGroovyMethods.execute
//
// Deleting config/groovymixin/unlock_sandbox.txt restores the sandbox.

unlockSandbox()

// Print what happened, so a pack author can see the state instead of guessing.
println "sandbox: " + sandboxStatus()

// If the unlock is pending, saying so is friendlier than a script that appears
// to do nothing.
if (isUnlockPending()) {
    println "Sandbox unlock is pending and will apply on the next launch."
}

// Everything the unlock deliberately leaves blocked, for auditing.
println "still blocked: " + stillBlocked()
