package w.core;

import java.util.Locale;

public enum Engine {
    GROOVY, KOTLIN, JAVASSIST, ASM, JANINO;

    public static Engine replacement(String engine, Integer mode) {
        Engine legacy = null;
        if (mode != null) {
            switch (mode) {
                case 0: legacy = JAVASSIST; break;
                case 1: legacy = ASM; break;
                case 2: legacy = GROOVY; break;
                default: throw new IllegalArgumentException("Expected mode 0 (Javassist), 1 (ASM) or 2 (Groovy)");
            }
        }
        if (engine == null || engine.trim().isEmpty()) return legacy == null ? GROOVY : legacy;
        for (Engine candidate : new Engine[]{GROOVY, ASM, JAVASSIST}) {
            if (candidate.name().equalsIgnoreCase(engine.trim())) {
                if (legacy != null && candidate != legacy) throw new IllegalArgumentException("Conflicting engine and mode");
                return candidate;
            }
        }
        throw new IllegalArgumentException("Expected engine groovy, asm or javassist");
    }

    public static Engine exec(String engine) {
        if (engine == null || engine.trim().isEmpty() || JANINO.name().equalsIgnoreCase(engine.trim())) return JANINO;
        if (KOTLIN.name().equalsIgnoreCase(engine.trim())) return KOTLIN;
        throw new IllegalArgumentException("Expected engine janino or kotlin");
    }

    public static Engine script(String engine) {
        if (engine == null || engine.trim().isEmpty()) return GROOVY;
        switch (engine.trim().toLowerCase(Locale.ROOT)) {
            case "groovy": return GROOVY;
            case "kotlin": return KOTLIN;
            default: throw new IllegalArgumentException("Expected engine groovy or kotlin");
        }
    }

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Engine eval(String engine) {
        if (script(engine) == GROOVY) return GROOVY;
        throw new IllegalArgumentException("Eval supports Groovy only. Use Exec with a top-level fun exec() for Kotlin.");
    }
}
