package io.github.brov3r.protegon.mixins;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that the extra-info wrappers invoke the original method with the arity of the
 * wrapped overload.
 */
class ConnectedPrivacyMixinTest {
    private static final String OPERATION_OWNER =
            "com/llamalad7/mixinextras/injector/wrapoperation/Operation";
    private static final String CALL_NAME = "call";

    @Test
    void twoArgumentWrapperCallsOriginalWithTwoArguments() throws Exception {
        assertFallbackArity("protegon$filterExtraInfo", 2);
    }

    @Test
    void forcedWrapperCallsOriginalWithThreeArguments() throws Exception {
        assertFallbackArity("protegon$filterForcedExtraInfo", 3);
    }

    private static void assertFallbackArity(String methodName, int expectedArity) throws IOException {
        ClassModel model = ClassFile.of().parse(readClassBytes());
        MethodModel method = model.methods().stream()
                .filter(candidate -> candidate.methodName().stringValue().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing mixin method " + methodName));

        List<CodeElement> elements = new ArrayList<>(method.code()
                .orElseThrow(() -> new AssertionError("Method " + methodName + " has no bytecode"))
                .elementList());

        int calls = 0;
        for (int index = 0; index < elements.size(); index++) {
            CodeElement element = elements.get(index);
            if (element instanceof InvokeInstruction invoke
                    && invoke.owner().asInternalName().equals(OPERATION_OWNER)
                    && invoke.name().stringValue().equals(CALL_NAME)) {
                calls++;
                assertThat(arraySizeBefore(elements, index))
                        .as("Operation.call argument count in %s", methodName)
                        .isEqualTo(expectedArity);
            }
        }

        assertThat(calls)
                .as("Operation.call invocations in %s", methodName)
                .isEqualTo(1);
    }

    private static int arraySizeBefore(List<CodeElement> elements, int callIndex) {
        for (int index = callIndex - 1; index >= 0; index--) {
            if (elements.get(index) instanceof NewReferenceArrayInstruction) {
                for (int candidate = index - 1; candidate >= 0; candidate--) {
                    if (elements.get(candidate) instanceof ConstantInstruction constant
                            && constant.constantValue() instanceof Integer size) {
                        return size;
                    }
                }
                break;
            }
        }
        throw new AssertionError("Cannot find the varargs array size before Operation.call");
    }

    private static byte[] readClassBytes() throws IOException {
        try (InputStream input = ConnectedPrivacyMixin.class
                .getResourceAsStream("ConnectedPrivacyMixin.class")) {
            assertThat(input)
                    .as("compiled mixin class resource")
                    .isNotNull();
            return input.readAllBytes();
        }
    }
}
