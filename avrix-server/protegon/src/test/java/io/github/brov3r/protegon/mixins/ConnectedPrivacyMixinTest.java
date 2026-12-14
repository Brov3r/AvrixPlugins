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
 * Verifies that the privacy wrappers invoke the original method with the arity of the
 * wrapped operation.
 */
class ConnectedPrivacyMixinTest {
    private static final String OPERATION_OWNER =
            "com/llamalad7/mixinextras/injector/wrapoperation/Operation";
    private static final String CALL_NAME = "call";

    @Test
    void connectedWrapperCallsOriginalWithThreeArguments() throws IOException {
        assertFallbackArity(ConnectedPrivacyMixin.class, "protegon$filterConnected", 3, 3);
    }

    @Test
    void roleChangeWrapperCallsOriginalWithTwoArguments() throws IOException {
        assertFallbackArity(ConnectedPrivacyMixin.class, "protegon$filterRoleBroadcast", 2, 1);
    }

    @Test
    void roleBroadcastWrapperCallsOriginalWithTwoArguments() throws IOException {
        assertFallbackArity(PlayerRoleBroadcastPrivacyMixin.class,
                "protegon$filterPlayerRoleBroadcast", 2, 1);
    }

    @Test
    void extraInfoBroadcastWrapperCallsOriginalWithTwoArguments() throws IOException {
        assertFallbackArity(ExtraInfoBroadcastPrivacyMixin.class,
                "protegon$filterExtraInfoBroadcast", 2, 1);
    }

    private static void assertFallbackArity(
            Class<?> mixinClass,
            String methodName,
            int expectedArity,
            int expectedCalls
    ) throws IOException {
        ClassModel model = ClassFile.of().parse(readClassBytes(mixinClass));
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
                .isEqualTo(expectedCalls);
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

    private static byte[] readClassBytes(Class<?> mixinClass) throws IOException {
        try (InputStream input = mixinClass
                .getResourceAsStream(mixinClass.getSimpleName() + ".class")) {
            assertThat(input)
                    .as("compiled mixin class resource for %s", mixinClass.getSimpleName())
                    .isNotNull();
            return input.readAllBytes();
        }
    }
}
