package com.openloom.apt;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code @DbLock} 编译期用法校验处理器：把可静态判定的误用挡在编译阶段，
 * 规则与 {@code DbLock} 注解 Javadoc 的「编译期可校验」部分一一对应。
 * <p>通过注解全限定名字符串读取注解（不依赖 common/core/solon 模块），
 * 违规使用以 {@link Diagnostic.Kind#ERROR} 报告使编译失败。</p>
 */
@SupportedAnnotationTypes("com.openloom.common.annotation.DbLock")
public class DbLockProcessor extends AbstractProcessor {
    /**
     * 注解全限定名
     */
    private static final String DB_LOCK = "com.openloom.common.annotation.DbLock";
    private static final String LOCK = "com.openloom.common.annotation.Lock";
    private static final String TRANSACTION = "org.noear.solon.data.annotation.Transaction";

    /**
     * 与行锁依赖的当前事务冲突的传播策略（对应 Solon TranPolicy 常量名，小写）
     */
    private static final Set<String> FORBIDDEN_POLICIES = Set.of("requires_new", "not_supported", "never");

    /**
     * 占位符名称允许的字符（与运行期 LockKeyResolver 的占位符规则保持一致）
     */
    private static final Pattern PLACEHOLDER_NAME = Pattern.compile("[A-Za-z0-9_.]+");

    /**
     * 锁 key 常量长度上限（预留租户前缀，最终锁键不超过表字段 255）
     */
    private static final int MAX_KEY_LENGTH = 200;

    /**
     * 业务名常量长度上限（表字段长度）
     */
    private static final int MAX_NAME_LENGTH = 128;

    private static final String PREFIX = "DbLock annotation usage error: ";

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        TypeElement annotationType = processingEnv.getElementUtils().getTypeElement(DB_LOCK);
        if (annotationType == null) {
            return false;
        }
        for (Element element : roundEnv.getElementsAnnotatedWith(annotationType)) {
            validate(element);
        }
        return false;
    }

    private void validate(Element element) {
        if (element.getKind() != ElementKind.METHOD) {
            error(element, "@DbLock can only be used on methods");
            return;
        }
        ExecutableElement method = (ExecutableElement) element;
        Set<Modifier> modifiers = method.getModifiers();
        if (!modifiers.contains(Modifier.PUBLIC)) {
            error(element, "method must be public");
        }
        if (modifiers.contains(Modifier.STATIC) || modifiers.contains(Modifier.FINAL)
                || modifiers.contains(Modifier.ABSTRACT) || modifiers.contains(Modifier.NATIVE)) {
            error(element, "method must not be static, final, abstract or native");
        }
        Element enclosing = method.getEnclosingElement();
        if (!(enclosing instanceof TypeElement owner)) {
            error(element, "enclosing type cannot be resolved");
            return;
        }
        if (owner.getKind() == ElementKind.INTERFACE || owner.getKind() == ElementKind.ENUM
                || owner.getKind() == ElementKind.ANNOTATION_TYPE) {
            error(element, "cannot be used on methods of interface, enum or annotation types");
        }
        if (owner.getModifiers().contains(Modifier.FINAL)) {
            error(element, "enclosing class must not be final, otherwise it cannot be proxied");
        }
        if (findAnnotation(method, LOCK) != null || findAnnotation(owner, LOCK) != null) {
            error(element, "must not be used together with @Lock (found on method or enclosing class)");
        }
        AnnotationMirror transaction = findAnnotation(method, TRANSACTION);
        if (transaction == null && !owner.getKind().isInterface()) {
            transaction = findAnnotation(owner, TRANSACTION);
        }
        if (transaction != null) {
            String policy = readEnumAttribute(transaction, "policy");
            if (policy != null && FORBIDDEN_POLICIES.contains(policy)) {
                error(element, "@Transaction policy must not be " + policy + " (conflicts with the current transaction required by DB row lock)");
            }
        }
        AnnotationMirror dbLock = findAnnotation(method, DB_LOCK);
        if (dbLock == null) {
            return;
        }
        String value = readStringAttribute(dbLock, "value");
        String name = readStringAttribute(dbLock, "name");
        if (value == null || value.isBlank()) {
            error(element, "value must not be blank");
        } else {
            if (value.length() > MAX_KEY_LENGTH) {
                error(element, "value length must not exceed " + MAX_KEY_LENGTH + ", actual " + value.length());
            }
            String placeholderError = checkPlaceholders(value);
            if (placeholderError != null) {
                error(element, "value " + placeholderError);
            }
        }
        if (name != null) {
            if (name.length() > MAX_NAME_LENGTH) {
                error(element, "name length must not exceed " + MAX_NAME_LENGTH + ", actual " + name.length());
            }
            String placeholderError = checkPlaceholders(name);
            if (placeholderError != null) {
                error(element, "name " + placeholderError);
            }
        }
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, PREFIX + message, element);
    }

    private static AnnotationMirror findAnnotation(Element element, String annotationType) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (mirror.getAnnotationType().asElement() instanceof TypeElement type
                    && type.getQualifiedName().contentEquals(annotationType)) {
                return mirror;
            }
        }
        return null;
    }

    private static AnnotationValue attributeValue(AnnotationMirror mirror, String name) {
        for (var entry : mirror.getElementValues().entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String readStringAttribute(AnnotationMirror mirror, String name) {
        AnnotationValue value = attributeValue(mirror, name);
        if (value == null || !(value.getValue() instanceof String text)) {
            return null;
        }
        return text;
    }

    private static String readEnumAttribute(AnnotationMirror mirror, String name) {
        AnnotationValue value = attributeValue(mirror, name);
        if (value == null) {
            return null;
        }
        Object raw = value.getValue();
        if (raw instanceof javax.lang.model.element.VariableElement variable) {
            return variable.getSimpleName().toString();
        }
        return null;
    }

    /**
     * 检查占位符是否成对闭合且名称字符合法
     *
     * @param text 待检查常量文本
     * @return 错误描述；合法时返回 null
     */
    private static String checkPlaceholders(String text) {
        int index = 0;
        while (true) {
            int start = text.indexOf("${", index);
            if (start < 0) {
                return null;
            }
            int end = text.indexOf('}', start + 2);
            if (end < 0) {
                return "placeholder \"${\" is not closed";
            }
            String name = text.substring(start + 2, end);
            if (!PLACEHOLDER_NAME.matcher(name).matches()) {
                return "placeholder \"${" + name + "}\" is invalid, only letters, digits, underscore and dot are allowed";
            }
            index = end + 1;
        }
    }
}
