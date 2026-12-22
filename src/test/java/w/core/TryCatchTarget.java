package w.core;

/** Outer methods whose own exception handlers cover the intercepted call. */
public class TryCatchTarget {
    int calls;
    int finallyRuns;
    int failures = 1;
    boolean failOddCalls;

    public String flaky() {
        calls++;
        if (failOddCalls ? calls % 2 == 1 : failures-- > 0) {
            throw new IllegalStateException("flaky");
        }
        return "ok";
    }

    public String insideCatch() {
        try {
            return flaky();
        } catch (Exception e) {
            return "outer:" + e.getMessage();
        }
    }

    public String insideFinally() {
        try {
            return flaky();
        } finally {
            finallyRuns++;
        }
    }

    public String twoCalls() {
        try {
            String first = flaky();
            failures = 1;
            String second = flaky();
            return first + "," + second;
        } catch (Exception e) {
            return "outer:" + e.getMessage();
        }
    }

    // The calls below run while other values are already on the operand stack.

    public String concat(String first) {
        return first + "," + flaky();
    }

    public String mixedArgs() {
        return join(1, 2L, 3.5f, 4.5, null, new int[]{5}, flaky());
    }

    private String join(int i, long l, float f, double d, Object none, int[] array, String s) {
        return i + "|" + l + "|" + f + "|" + d + "|" + none + "|" + array[0] + "|" + s;
    }

    public String constructorArg() {
        return new StringBuilder(flaky()).append("!").toString();
    }

    public String twoInOneExpression() {
        return "<" + flaky() + "," + flaky() + ">";
    }

    public String afterBranches(boolean flag) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            out.append(flag ? "a" : "b").append(i + (flag ? flaky() : "none"));
        }
        return out.toString();
    }
}
