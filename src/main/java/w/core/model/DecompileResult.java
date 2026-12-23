package w.core.model;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

@Data
public class DecompileResult {
    private String className;
    private String source;
    private int[] lineMapping;
    private List<SourceLine> sourceLines = new ArrayList<>();
    private String mappingWarning;

    @Data
    public static class SourceLine {
        private final String declaringClass;
        private final String method;
        private final String descriptor;
        private final int originalLine;
        @EqualsAndHashCode.Exclude
        private final List<Integer> decompiledLines = new ArrayList<>();
    }

    private List<InvocationSite> invocations = new ArrayList<>();

    @Data
    public static class InvocationSite {
        private String declaringClass;
        private String outerMethod;
        private String outerDescriptor;
        private int originalLine;
        private Integer decompiledLine;
        private String opcode;
        private String owner;
        private String name;
        private String descriptor;
        private boolean interfaceCall;

        public String getOuterSignature() {
            return declaringClass + "#" + outerMethod;
        }

        public String getInnerSignature() {
            return owner + "#" + name;
        }
    }
}
