package com.avrix.api.events;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandles;

import static java.lang.classfile.ClassFile.ACC_PUBLIC;
import static java.lang.classfile.ClassFile.ACC_SUPER;
import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies registration behavior when methods still carry the old annotation format in bytecode.
 */
class LegacySubscriptionTest {

    @Test
    @DisplayName("Should skip legacy annotations and still register a valid method from the same listener")
    void shouldSkipLegacyAnnotations() throws ReflectiveOperationException {
        Object listener = createListener();
        int tickSubscribers = EventManager.getSubscriberCount("OnTick");
        int gameStartSubscribers = EventManager.getSubscriberCount("OnGameStart");

        EventManager.register(listener);
        try {
            assertThat(EventManager.getSubscriberCount("OnTick")).isEqualTo(tickSubscribers);
            assertThat(EventManager.getSubscriberCount("OnGameStart")).isEqualTo(gameStartSubscribers);
            assertThat(EventManager.hasListeners("Test_LegacyCustom")).isFalse();
            assertThat(EventManager.getSubscriberCount("Test_CurrentSubscription")).isEqualTo(1);
        } finally {
            EventManager.unregister(listener);
        }
    }

    private static Object createListener() throws ReflectiveOperationException {
        ClassDesc listener = ClassDesc.of("com.avrix.api.events.LegacyEventListener");
        ClassDesc defaultEvents = ClassDesc.of(DefaultEvents.class.getName());
        byte[] bytecode = ClassFile.of().build(listener, builder -> {
            builder.withFlags(ACC_PUBLIC | ACC_SUPER)
                    .withMethodBody(INIT_NAME, MTD_void, ACC_PUBLIC,
                            code -> code.aload(0).invokespecial(CD_Object, INIT_NAME, MTD_void).return_());
            addSubscriber(builder, "onLegacyEnum",
                    AnnotationElement.of("value", AnnotationValue.ofEnum(defaultEvents, "ON_GAME_START")));
            addSubscriber(builder, "onLegacyCustom", AnnotationElement.ofString("custom", "Test_LegacyCustom"));
            addSubscriber(builder, "onLegacyImplicitTick");
            addSubscriber(builder, "onCurrent", AnnotationElement.ofString("value", "Test_CurrentSubscription"));
        });
        return MethodHandles.lookup().defineHiddenClass(bytecode, true).lookupClass()
                .getDeclaredConstructor().newInstance();
    }

    private static void addSubscriber(ClassBuilder builder, String methodName, AnnotationElement... elements) {
        Annotation annotation = Annotation.of(ClassDesc.of(SubscribeEvent.class.getName()), elements);
        builder.withMethod(methodName, MTD_void, ACC_PUBLIC, method -> method
                .with(RuntimeVisibleAnnotationsAttribute.of(annotation))
                .withCode(CodeBuilder::return_));
    }
}
