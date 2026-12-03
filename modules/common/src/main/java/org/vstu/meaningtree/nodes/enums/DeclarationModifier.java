package org.vstu.meaningtree.nodes.enums;

public enum DeclarationModifier {
    PUBLIC,
    PRIVATE,
    PROTECTED,
    ABSTRACT,
    VIRTUAL,
    CONST,
    STATIC,
    /**
     * Метод объявлен переопределяющим в исходном коде: {@code @Override} в Java, {@code override}
     * в C++. Это запись автора, а не результат анализа: какой метод переопределён, говорит
     * {@code MethodDeclaration.getOverriddenFrom()}.
     */
    OVERRIDE,
}
