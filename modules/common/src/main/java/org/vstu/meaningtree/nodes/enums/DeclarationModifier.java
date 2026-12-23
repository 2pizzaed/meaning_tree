package org.vstu.meaningtree.nodes.enums;

public enum DeclarationModifier {
    PUBLIC,
    PRIVATE,
    PROTECTED,
    ABSTRACT,
    VIRTUAL,
    /**
     * Метод нельзя переопределить, от класса нельзя наследоваться: {@code final} в Java и C++.
     * Константность переменной и поля сюда не входит, она хранится в типе
     * ({@code Type.isConst()}): {@code final int x} в Java записывается как {@code const int x}.
     */
    FINAL,
    STATIC,
    /** В C++ метод можно вызвать на константном объекте. Константность поля хранится в Type. */
    CONST,
    /**
     * Метод объявлен переопределяющим в исходном коде: {@code @Override} в Java, {@code override}
     * в C++. Это запись автора, а не результат анализа: какой метод переопределён, говорит
     * {@code MethodDeclaration.getOverriddenFrom()}.
     */
    OVERRIDE,
}
