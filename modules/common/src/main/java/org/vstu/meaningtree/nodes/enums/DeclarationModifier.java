package org.vstu.meaningtree.nodes.enums;

public enum DeclarationModifier {
    PUBLIC,
    PRIVATE,
    PROTECTED,
    ABSTRACT,
    VIRTUAL,
    /** Запрет наследования класса или переопределения метода в Java и C++. */
    FINAL,
    /** Java final у поля, локальной переменной или параметра запрещает повторное присваивание. */
    READONLY,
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
