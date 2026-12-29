package net.sideways_sky.geyserrecipefixpatcher.transform;

import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Applies one small, targeted edit to Geyser_Recipe_Fix.class, and detects
 * one structure that means the jar is too old for this patcher:
 *
 * 1. Right after {@code logger = getLogger();} inside {@code onEnable()},
 *    we insert one call to our own injected
 *    {@code FoliaRuntimeSupport.onEnable()} helper.
 *
 * 2. Geyser Recipe Fix 1.6 and newer allocate the {@code openMenus} map as
 *    a {@code ConcurrentHashMap} in the static initializer. Older builds
 *    allocate a plain {@code HashMap}, which is not safe to touch from
 *    multiple region threads on Folia. We used to swap that allocation
 *    ourselves; 1.6 fixed it upstream, so we no longer patch it - we only
 *    detect it, so JarPatcher can refuse to install a pre-1.6 build instead
 *    of silently leaving an unsafe map in place.
 *
 * Nothing else in the class is touched; every other method's bytecode
 * passes through unchanged.
 */
public final class MainClassTransformer extends ClassVisitor {

    private static final String HASHMAP = "java/util/HashMap";
    private static final String HELPER_OWNER = "net/sideways_sky/geyserrecipefix/FoliaRuntimeSupport";

    private PlainHashMapDetector hashMapDetector;
    private LoggerAssignmentHook loggerHookVisitor;

    public MainClassTransformer(ClassVisitor cv) {
        super(Opcodes.ASM9, cv);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);

        if ("<clinit>".equals(name)) {
            hashMapDetector = new PlainHashMapDetector(mv);
            return hashMapDetector;
        }
        if ("onEnable".equals(name) && "()V".equals(descriptor)) {
            loggerHookVisitor = new LoggerAssignmentHook(mv);
            return loggerHookVisitor;
        }
        return mv;
    }

    /**
     * True if the static initializer still allocates a plain {@code HashMap}
     * for {@code openMenus} - i.e. this is a Geyser Recipe Fix build older
     * than 1.6, which fixed that upstream. JarPatcher turns this into a
     * hard failure rather than installing the jar.
     */
    public boolean foundPlainHashMap() {
        return hashMapDetector != null && hashMapDetector.found;
    }

    /** True only if the `logger = getLogger();` assignment was actually found and hooked. */
    public boolean appliedLoggerHook() {
        return loggerHookVisitor != null && loggerHookVisitor.applied;
    }

    /** Detects (without changing) a `new HashMap()` allocation in <clinit>. */
    private static final class PlainHashMapDetector extends MethodVisitor {
        boolean found = false;

        PlainHashMapDetector(MethodVisitor mv) {
            super(Opcodes.ASM9, mv);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            if (opcode == Opcodes.NEW && HASHMAP.equals(type)) {
                found = true;
            }
            super.visitTypeInsn(opcode, type);
        }
    }

    /** Inserts a call to FoliaRuntimeSupport.onEnable() right after `logger = getLogger();`. */
    private static final class LoggerAssignmentHook extends MethodVisitor {
        boolean applied = false;

        LoggerAssignmentHook(MethodVisitor mv) {
            super(Opcodes.ASM9, mv);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(opcode, owner, name, descriptor);
            if (opcode == Opcodes.PUTSTATIC && "logger".equals(name) && "Ljava/util/logging/Logger;".equals(descriptor)) {
                super.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER_OWNER, "onEnable", "()V", false);
                applied = true;
            }
        }
    }
}