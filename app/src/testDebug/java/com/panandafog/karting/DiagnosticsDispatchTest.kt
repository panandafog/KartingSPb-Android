package com.panandafog.karting

import java.lang.reflect.Modifier
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagnosticsDispatchTest {
    @Test fun debugApplicationImplementsEveryCompiledDiagnosticsMethod() {
        // Check the generated Composer and mask parameters as well as the Kotlin arguments.
        for (method in Diagnostics::class.java.declaredMethods) {
            if (!Modifier.isAbstract(method.modifiers)) continue
            val implementation = DebugApplication::class.java.getMethod(method.name, *method.parameterTypes)
            assertFalse("Missing concrete implementation of $method", Modifier.isAbstract(implementation.modifiers))
        }
    }
}
