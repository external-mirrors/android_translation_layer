import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class SubtypeCheckPlugin implements Plugin {
    public static final String NAME = "SubtypeCheck";
    private static final String ARITHMETIC_MESSAGE =
            "pointer arithmetic in Java is not allowed";

    private static final Set<Tree.Kind> ARITHMETIC_BINARY = EnumSet.of(
            Tree.Kind.PLUS, Tree.Kind.MINUS, Tree.Kind.MULTIPLY, Tree.Kind.DIVIDE,
            Tree.Kind.REMAINDER, Tree.Kind.LEFT_SHIFT, Tree.Kind.RIGHT_SHIFT,
            Tree.Kind.UNSIGNED_RIGHT_SHIFT, Tree.Kind.AND, Tree.Kind.OR, Tree.Kind.XOR);
    private static final Set<Tree.Kind> ARITHMETIC_UNARY = EnumSet.of(
            Tree.Kind.UNARY_PLUS, Tree.Kind.UNARY_MINUS, Tree.Kind.PREFIX_INCREMENT,
            Tree.Kind.PREFIX_DECREMENT, Tree.Kind.POSTFIX_INCREMENT,
            Tree.Kind.POSTFIX_DECREMENT, Tree.Kind.BITWISE_COMPLEMENT);
    private static final Set<Tree.Kind> COMPARISON = EnumSet.of(
            Tree.Kind.EQUAL_TO, Tree.Kind.NOT_EQUAL_TO, Tree.Kind.LESS_THAN,
            Tree.Kind.LESS_THAN_EQUAL, Tree.Kind.GREATER_THAN, Tree.Kind.GREATER_THAN_EQUAL);

    /* names containing a '.' match the qualified name, all others the simple name */
    private final Set<String> qualifiedNames = new HashSet<>();
    private Trees trees;
    private Types types;
    private Elements elements;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public void init(JavacTask task, String... args) {
        trees = Trees.instance(task);
        types = task.getTypes();
        elements = task.getElements();

        /* brand annotations are configurable so the checker is not tied to @p */
        if (args.length == 0)
            qualifiedNames.add("android.atl.annotation.p");
        for (String arg : args) {
            for (String part : arg.split(",")) {
                String name = part.trim();
                if (name.isEmpty())
                    continue;
                qualifiedNames.add(name);
            }
        }

        task.addTaskListener(new TaskListener() {
            @Override
            public void finished(TaskEvent event) {
                /* ANALYZE fires once per top-level class, after it has been attributed */
                if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null)
                    return;
                TreePath path = trees.getPath(event.getTypeElement());
                if (path != null)
                    new Checker().scan(path, null);
            }
        });
    }

    private boolean isBrandAnnotation(Element element) {
        if (!(element instanceof TypeElement))
            return false;
        TypeElement type = (TypeElement) element;
        return qualifiedNames.contains(type.getQualifiedName().toString());
    }

    /* the single canonical form of a brand annotation, used for mirrors and trees alike */
    private static String annotationKey(TypeElement type, Map<String, Object> values) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            parts.add(entry.getKey() + "=" + entry.getValue());
        }
        return type.getQualifiedName() + "(" + String.join(",", parts) + ")";
    }

    private Map<String, Object> annotationValues(AnnotationMirror annotation) {
        Map<String, Object> values = new TreeMap<>();
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(annotation).entrySet()) {
            values.put(entry.getKey().getSimpleName().toString(), entry.getValue().getValue());
        }
        return values;
    }

    private Map<String, Object> annotationValues(TypeElement type, TreePath annotationPath) {
        Map<String, Object> values = new TreeMap<>();
        for (ExecutableElement member : ElementFilter.methodsIn(type.getEnclosedElements())) {
            AnnotationValue defaultValue = member.getDefaultValue();
            if (defaultValue != null)
                values.put(member.getSimpleName().toString(), defaultValue.getValue());
        }
        for (ExpressionTree argument : ((AnnotationTree) annotationPath.getLeaf()).getArguments()) {
            String name = "value";
            ExpressionTree expression = argument;
            if (argument instanceof AssignmentTree) {
                AssignmentTree assignment = (AssignmentTree) argument;
                name = assignment.getVariable().toString();
                expression = assignment.getExpression();
            }
            values.put(name, constantValue(new TreePath(annotationPath, expression)));
        }
        return values;
    }

    /* the value javac would store for an annotation argument, as far as the tree API exposes it */
    private Object constantValue(TreePath path) {
        Tree tree = path.getLeaf();
        if (tree instanceof ParenthesizedTree)
            return constantValue(new TreePath(path, ((ParenthesizedTree) tree).getExpression()));
        if (tree instanceof LiteralTree)
            return ((LiteralTree) tree).getValue();
        Element element = trees.getElement(path);
        if (element instanceof VariableElement) {
            Object constant = ((VariableElement) element).getConstantValue();
            if (constant != null)
                return constant;
            if (element.getKind() == ElementKind.ENUM_CONSTANT)
                return element;
        }
        return tree.toString();
    }

    private Typed fromType(TypeMirror type) {
        if (type == null)
            return new Typed(null, null);
        List<String> keys = new ArrayList<>();
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            Element element = annotation.getAnnotationType().asElement();
            if (isBrandAnnotation(element))
                keys.add(annotationKey((TypeElement) element, annotationValues(annotation)));
        }
        return new Typed(type, brand(keys));
    }

    private String brandOf(TreePath parent, List<? extends AnnotationTree> annotations) {
        List<String> keys = new ArrayList<>();
        for (AnnotationTree annotation : annotations) {
            TreePath annotationPath = new TreePath(parent, annotation);
            Element element = trees.getElement(
                    new TreePath(annotationPath, annotation.getAnnotationType()));
            if (isBrandAnnotation(element))
                keys.add(annotationKey((TypeElement) element,
                        annotationValues((TypeElement) element, annotationPath)));
        }
        return brand(keys);
    }

    /* the sorted brand annotations of a type, or null; two types share a brand iff these are equal */
    private static String brand(List<String> keys) {
        if (keys.isEmpty())
            return null;
        Collections.sort(keys);
        return "@" + String.join(" @", keys);
    }

    /* type annotations are not always attached to the mirror of a type tree, so fall back to the tree */
    private Typed fromTypeTree(TreePath typePath) {
        Typed typed = fromType(trees.getTypeMirror(typePath));
        if (typed.branded() || !(typePath.getLeaf() instanceof AnnotatedTypeTree))
            return typed;
        String brand = brandOf(typePath, ((AnnotatedTypeTree) typePath.getLeaf()).getAnnotations());
        return brand != null ? new Typed(typed.type, brand) : typed;
    }

    private boolean isNumeric(TypeMirror type) {
        TypeKind kind = type.getKind();
        if (kind == TypeKind.DECLARED) {
            try {
                kind = types.unboxedType(type).getKind();
            } catch (IllegalArgumentException notBoxed) {
                return false;
            }
        }
        switch (kind) {
            case BYTE:
            case SHORT:
            case INT:
            case LONG:
            case CHAR:
            case FLOAT:
            case DOUBLE:
                return true;
            default:
                return false;
        }
    }

    private static LiteralTree literal(Tree tree) {
        switch (tree.getKind()) {
            case PARENTHESIZED:
                return literal(((ParenthesizedTree) tree).getExpression());
            case TYPE_CAST:
                return literal(((TypeCastTree) tree).getExpression());
            case UNARY_PLUS:
            case UNARY_MINUS:
                return literal(((UnaryTree) tree).getExpression());
            default:
                return tree instanceof LiteralTree ? (LiteralTree) tree : null;
        }
    }

    private static boolean isLiteralZero(Tree tree) {
        LiteralTree literal = literal(tree);
        Object value = literal != null ? literal.getValue() : null;
        if (value instanceof Number)
            return ((Number) value).doubleValue() == 0.0d;
        return value instanceof Character && (Character) value == 0;
    }

    private static boolean isNullLiteral(Tree tree) {
        LiteralTree literal = literal(tree);
        return literal != null && literal.getKind() == Tree.Kind.NULL_LITERAL;
    }

    /* literal zero (numeric targets) and null (reference targets) carry every brand */
    private boolean isNeutralLiteral(Typed target, Tree value) {
        if (value == null || target.type == null)
            return false;
        if (!target.type.getKind().isPrimitive() && isNullLiteral(value))
            return true;
        return isNumeric(target.type) && isLiteralZero(value);
    }

    /* a branded value keeps its exact type: no widening, narrowing, boxing or unboxing */
    private boolean sameType(Typed target, Typed value) {
        /* missing or erroneous types have already been reported by javac */
        if (target.type == null || value.type == null
                || target.type.getKind() == TypeKind.ERROR || value.type.getKind() == TypeKind.ERROR)
            return true;
        return types.isSameType(types.erasure(target.type), types.erasure(value.type));
    }

    /* brands inside array components and type arguments must match exactly as well */
    private boolean sameNestedBrands(TypeMirror target, TypeMirror value) {
        if (target == null || value == null || target.getKind() != value.getKind())
            return true;
        switch (target.getKind()) {
            case ARRAY:
                return sameBrands(((ArrayType) target).getComponentType(),
                        ((ArrayType) value).getComponentType());
            case WILDCARD:
                return sameBrands(((WildcardType) target).getExtendsBound(),
                        ((WildcardType) value).getExtendsBound())
                        && sameBrands(((WildcardType) target).getSuperBound(),
                        ((WildcardType) value).getSuperBound());
            case DECLARED:
                break;
            default:
                return true;
        }
        List<? extends TypeMirror> targetArguments = ((DeclaredType) target).getTypeArguments();
        List<? extends TypeMirror> valueArguments =
                superArguments((DeclaredType) value, ((DeclaredType) target).asElement());
        /* raw types have no arguments to compare; javac warns about them already */
        if (valueArguments == null || valueArguments.size() != targetArguments.size())
            return true;
        for (int i = 0; i < targetArguments.size(); i++) {
            if (!sameBrands(targetArguments.get(i), valueArguments.get(i)))
                return false;
        }
        return true;
    }

    private boolean sameBrands(TypeMirror target, TypeMirror value) {
        if (target == null || value == null)
            return true;
        if (target.getKind() == TypeKind.WILDCARD && value.getKind() != TypeKind.WILDCARD) {
            WildcardType wildcard = (WildcardType) target;
            return sameBrands(wildcard.getExtendsBound() != null
                    ? wildcard.getExtendsBound() : wildcard.getSuperBound(), value);
        }
        return Objects.equals(fromType(target).brand, fromType(value).brand)
                && sameNestedBrands(target, value);
    }

    /*
     * the type arguments of the supertype of 'type' declared by 'element', or null;
     * Types.directSupertypes drops type annotations, so substitute by hand
     */
    private List<? extends TypeMirror> superArguments(DeclaredType type, Element element) {
        TypeElement declaration = (TypeElement) type.asElement();
        if (declaration.equals(element))
            return type.getTypeArguments();
        if (type.getTypeArguments().size() != declaration.getTypeParameters().size())
            return null;
        Map<Element, TypeMirror> bindings = new HashMap<>();
        for (int i = 0; i < type.getTypeArguments().size(); i++) {
            bindings.put(declaration.getTypeParameters().get(i), type.getTypeArguments().get(i));
        }
        for (TypeMirror supertype : types.directSupertypes(declaration.asType())) {
            List<? extends TypeMirror> found = supertype.getKind() == TypeKind.DECLARED
                    ? superArguments((DeclaredType) supertype, element)
                    : null;
            if (found == null)
                continue;
            List<TypeMirror> substituted = new ArrayList<>();
            for (TypeMirror argument : found) {
                substituted.add(substitute(argument, bindings));
            }
            return substituted;
        }
        return null;
    }

    private TypeMirror substitute(TypeMirror type, Map<Element, TypeMirror> bindings) {
        if (type == null)
            return null;
        switch (type.getKind()) {
            case TYPEVAR:
                return bindings.getOrDefault(((TypeVariable) type).asElement(), type);
            case ARRAY:
                return types.getArrayType(
                        substitute(((ArrayType) type).getComponentType(), bindings));
            case WILDCARD:
                return types.getWildcardType(
                        substitute(((WildcardType) type).getExtendsBound(), bindings),
                        substitute(((WildcardType) type).getSuperBound(), bindings));
            case DECLARED: {
                DeclaredType declared = (DeclaredType) type;
                if (declared.getTypeArguments().isEmpty())
                    return type;
                TypeMirror[] arguments = new TypeMirror[declared.getTypeArguments().size()];
                for (int i = 0; i < arguments.length; i++) {
                    arguments[i] = substitute(declared.getTypeArguments().get(i), bindings);
                }
                return types.getDeclaredType((TypeElement) declared.asElement(), arguments);
            }
            default:
                return type;
        }
    }

    /* javac does not keep type annotations in inferred type arguments, so they carry no brands */
    private boolean isInferred(TreePath path) {
        Tree tree = path.getLeaf();
        if (tree instanceof ParenthesizedTree)
            return isInferred(new TreePath(path, ((ParenthesizedTree) tree).getExpression()));
        if (tree instanceof NewClassTree) {
            Tree created = ((NewClassTree) tree).getIdentifier();
            return created instanceof ParameterizedTypeTree
                    && ((ParameterizedTypeTree) created).getTypeArguments().isEmpty();
        }
        if (!(tree instanceof MethodInvocationTree)
                || !((MethodInvocationTree) tree).getTypeArguments().isEmpty())
            return false;
        Element method = trees.getElement(
                new TreePath(path, ((MethodInvocationTree) tree).getMethodSelect()));
        return method instanceof ExecutableElement
                && !((ExecutableElement) method).getTypeParameters().isEmpty();
    }

    private boolean assignable(Typed target, Typed value, TreePath valuePath) {
        if (!Objects.equals(target.brand, value.brand))
            return target.branded() && !value.branded() && valuePath != null
                    && isNeutralLiteral(target, valuePath.getLeaf());
        if (target.branded() && !sameType(target, value))
            return false;
        return (valuePath != null && isInferred(valuePath))
                || sameNestedBrands(target.type, value.type);
    }

    private String describe(Typed typed) {
        String type = typed.type != null ? typeName(typed.type) : "unknown";
        return typed.branded() ? typed.brand + " " + type : type;
    }

    /* the top-level brand is shown separately; nested brands only appear in toString() */
    private String typeName(TypeMirror type) {
        if (type.getKind().isPrimitive())
            return type.getKind().name().toLowerCase(Locale.ROOT);
        if (type.getKind() == TypeKind.DECLARED && ((DeclaredType) type).getTypeArguments().isEmpty())
            return types.erasure(type).toString();
        return type.toString();
    }

    private void error(TreePath path, String message) {
        trees.printMessage(Diagnostic.Kind.ERROR, message,
                path.getLeaf(), path.getCompilationUnit());
    }

    private static boolean isObjectMethod(ExecutableElement method) {
        String name = method.getSimpleName().toString();
        int arity = method.getParameters().size();
        return (name.equals("equals") && arity == 1)
                || ((name.equals("hashCode") || name.equals("toString")) && arity == 0);
    }

    private final class Checker extends TreePathScanner<Void, Void> {
        private final Map<Tree, Typed> typedCache = new IdentityHashMap<>();
        private final TypeMirror stringType = elements.getTypeElement("java.lang.String").asType();
        private final ExecutableElement iteratorMethod = ElementFilter.methodsIn(
                elements.getTypeElement("java.lang.Iterable").getEnclosedElements()).stream()
                .filter(method -> method.getSimpleName().contentEquals("iterator"))
                .findFirst().orElseThrow();

        private Typed typedOf(TreePath path) {
            Typed typed = typedCache.get(path.getLeaf());
            if (typed == null) {
                typed = computeTyped(path);
                typedCache.put(path.getLeaf(), typed);
            }
            return typed;
        }

        private Typed computeTyped(TreePath path) {
            Tree tree = path.getLeaf();
            switch (tree.getKind()) {
                case PARENTHESIZED:
                    return typedOf(new TreePath(path, ((ParenthesizedTree) tree).getExpression()));
                case TYPE_CAST:
                    return fromTypeTree(new TreePath(path, ((TypeCastTree) tree).getType()));
                case IDENTIFIER:
                case MEMBER_SELECT: {
                    Element element = trees.getElement(path);
                    if (element != null
                            && element.getKind() != ElementKind.PACKAGE
                            && element.getKind() != ElementKind.MODULE
                            && element.asType() != null)
                        return fromType(element.asType());
                    return fromType(trees.getTypeMirror(path));
                }
                case METHOD_INVOCATION:
                    return invocationResult(path);
                case CONDITIONAL_EXPRESSION: {
                    Typed merged = merge(path, branchPaths(path));
                    return merged != null ? merged : fromType(trees.getTypeMirror(path));
                }
                case ASSIGNMENT:
                    return typedOf(new TreePath(path, ((AssignmentTree) tree).getVariable()));
                default:
                    return fromType(trees.getTypeMirror(path));
            }
        }

        private Typed invocationResult(TreePath path) {
            Typed result = fromType(trees.getTypeMirror(path));
            if (result.branded())
                return result;
            MethodInvocationTree invocation = (MethodInvocationTree) path.getLeaf();
            Element element = trees.getElement(new TreePath(path, invocation.getMethodSelect()));
            if (!(element instanceof ExecutableElement))
                return result;
            Typed declared = fromType(invokedType(path, (ExecutableElement) element).getReturnType());
            return declared.branded() ? declared : result;
        }

        /* the method signature as seen from the receiver, i.e. with class type arguments substituted */
        private ExecutableType invokedType(TreePath invocationPath, ExecutableElement method) {
            ExpressionTree select = ((MethodInvocationTree) invocationPath.getLeaf()).getMethodSelect();
            TypeMirror receiver;
            if (select instanceof MemberSelectTree)
                receiver = trees.getTypeMirror(new TreePath(new TreePath(invocationPath, select),
                        ((MemberSelectTree) select).getExpression()));
            else
                receiver = enclosingClassType(invocationPath);
            return memberType(receiver, method);
        }

        private ExecutableType memberType(TypeMirror receiver, ExecutableElement method) {
            if (receiver != null && receiver.getKind() == TypeKind.DECLARED
                    && !method.getModifiers().contains(Modifier.STATIC)) {
                try {
                    TypeMirror member = types.asMemberOf((DeclaredType) receiver, method);
                    if (member.getKind() == TypeKind.EXECUTABLE)
                        return (ExecutableType) member;
                } catch (IllegalArgumentException notAMember) {
                    /* fall back to the declared signature */
                }
            }
            return (ExecutableType) method.asType();
        }

        private TypeMirror enclosingClassType(TreePath path) {
            for (TreePath current = path; current != null; current = current.getParentPath()) {
                if (current.getLeaf() instanceof ClassTree) {
                    Element element = trees.getElement(current);
                    return element != null ? element.asType() : null;
                }
            }
            return null;
        }

        /* the common brand of all results, or null if they cannot be reconciled */
        private Typed merge(TreePath path, List<TreePath> results) {
            Typed branded = null;
            for (TreePath result : results) {
                Typed typed = typedOf(result);
                if (!typed.branded())
                    continue;
                if (branded == null)
                    branded = typed;
                else if (!branded.brand.equals(typed.brand) || !sameType(branded, typed))
                    return null;
            }
            Typed first = null;
            for (TreePath result : results) {
                if (isNullLiteral(result.getLeaf()))
                    continue;
                if (first == null)
                    first = typedOf(result);
                else if (!sameNestedBrands(first.type, typedOf(result).type))
                    return null;
            }
            TypeMirror type = trees.getTypeMirror(path);
            if (branded == null)
                return fromType(type);
            for (TreePath result : results) {
                if (!typedOf(result).branded() && !isNeutralLiteral(branded, result.getLeaf()))
                    return null;
            }
            return new Typed(type != null ? type : branded.type, branded.brand);
        }

        private List<TreePath> branchPaths(TreePath path) {
            ConditionalExpressionTree conditional = (ConditionalExpressionTree) path.getLeaf();
            return List.of(new TreePath(path, conditional.getTrueExpression()),
                    new TreePath(path, conditional.getFalseExpression()));
        }

        private boolean isStringConcatenation(Tree.Kind kind, TypeMirror resultType) {
            return (kind == Tree.Kind.PLUS || kind == Tree.Kind.PLUS_ASSIGNMENT)
                    && resultType != null
                    && resultType.getKind() == TypeKind.DECLARED
                    && types.isSameType(types.erasure(resultType), stringType);
        }

        private void checkConversion(TreePath reportPath, Typed target, Typed value,
                                     TreePath valuePath, String prefix) {
            if (assignable(target, value, valuePath))
                return;
            if (target.branded() && target.brand.equals(value.brand))
                prefix = sameType(target, value)
                        ? "incompatible subtype brands in type arguments or array elements"
                        : "subtype-branded value must keep its exact type";
            else if (Objects.equals(target.brand, value.brand))
                prefix = "incompatible subtype brands in type arguments or array elements";
            error(reportPath, prefix + ": expected '" + describe(target)
                    + "' but found '" + describe(value) + "'");
        }

        private void checkConversion(TreePath valuePath, Typed target, String prefix) {
            checkConversion(valuePath, target, typedOf(valuePath), valuePath, prefix);
        }

        private void checkReturn(TreePath valuePath, TypeMirror returnType) {
            if (returnType != null && returnType.getKind() != TypeKind.VOID)
                checkConversion(valuePath, fromType(returnType),
                        "incompatible subtype brand for return");
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (node.getInitializer() != null) {
                Element element = trees.getElement(path);
                if (element instanceof VariableElement)
                    checkConversion(new TreePath(path, node.getInitializer()),
                            fromType(element.asType()), "incompatible subtype brands in assignment");
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitAssignment(AssignmentTree node, Void unused) {
            TreePath path = getCurrentPath();
            checkConversion(new TreePath(path, node.getExpression()),
                    typedOf(new TreePath(path, node.getVariable())),
                    "incompatible subtype brands in assignment");
            return super.visitAssignment(node, unused);
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree node, Void unused) {
            TreePath path = getCurrentPath();
            TreePath variablePath = new TreePath(path, node.getVariable());
            Typed target = typedOf(variablePath);
            Typed value = typedOf(new TreePath(path, node.getExpression()));
            if ((target.branded() || value.branded())
                    && !isStringConcatenation(node.getKind(), trees.getTypeMirror(variablePath)))
                error(path, ARITHMETIC_MESSAGE);
            return super.visitCompoundAssignment(node, unused);
        }

        @Override
        public Void visitBinary(BinaryTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (COMPARISON.contains(node.getKind()))
                checkComparison(path, node);
            else if (ARITHMETIC_BINARY.contains(node.getKind()))
                checkArithmetic(path, node);
            return super.visitBinary(node, unused);
        }

        private void checkComparison(TreePath path, BinaryTree node) {
            Typed left = typedOf(new TreePath(path, node.getLeftOperand()));
            Typed right = typedOf(new TreePath(path, node.getRightOperand()));
            if (left.branded() && right.branded() && !left.brand.equals(right.brand))
                error(path, "cannot compare different subtype brands: '"
                        + describe(left) + "' and '" + describe(right) + "'");
        }

        private void checkArithmetic(TreePath path, BinaryTree node) {
            Typed left = typedOf(new TreePath(path, node.getLeftOperand()));
            Typed right = typedOf(new TreePath(path, node.getRightOperand()));
            if ((left.branded() || right.branded())
                    && !isStringConcatenation(node.getKind(), trees.getTypeMirror(path)))
                error(path, ARITHMETIC_MESSAGE);
        }

        @Override
        public Void visitUnary(UnaryTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (ARITHMETIC_UNARY.contains(node.getKind())
                    && typedOf(new TreePath(path, node.getExpression())).branded())
                error(path, ARITHMETIC_MESSAGE);
            return super.visitUnary(node, unused);
        }

        @Override
        public Void visitTypeCast(TypeCastTree node, Void unused) {
            TreePath path = getCurrentPath();
            Typed target = fromTypeTree(new TreePath(path, node.getType()));
            Typed value = typedOf(new TreePath(path, node.getExpression()));
            if (target.branded() && value.branded() && !target.brand.equals(value.brand))
                error(path, "cannot cast between different subtype brands: '"
                        + describe(value) + "' to '" + describe(target) + "'");
            return super.visitTypeCast(node, unused);
        }

        @Override
        public Void visitConditionalExpression(ConditionalExpressionTree node, Void unused) {
            TreePath path = getCurrentPath();
            List<TreePath> branches = branchPaths(path);
            if (merge(path, branches) == null)
                error(path, "conditional branches have incompatible subtype brands: '"
                        + describe(typedOf(branches.get(0))) + "' and '"
                        + describe(typedOf(branches.get(1))) + "'");
            return super.visitConditionalExpression(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            TreePath path = getCurrentPath();
            Element element = trees.getElement(new TreePath(path, node.getMethodSelect()));
            if (element instanceof ExecutableElement) {
                ExecutableElement method = (ExecutableElement) element;
                checkArguments(path, node.getArguments(), method, invokedType(path, method));
            }
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree node, Void unused) {
            TreePath path = getCurrentPath();
            Element element = trees.getElement(path);
            if (element instanceof ExecutableElement) {
                ExecutableElement constructor = (ExecutableElement) element;
                checkArguments(path, node.getArguments(), constructor,
                        memberType(trees.getTypeMirror(path), constructor));
            }
            return super.visitNewClass(node, unused);
        }

        private void checkArguments(TreePath callPath, List<? extends ExpressionTree> arguments,
                                    ExecutableElement method, ExecutableType methodType) {
            List<? extends TypeMirror> parameters = methodType.getParameterTypes();
            if (parameters.isEmpty())
                return;
            int last = parameters.size() - 1;
            for (int i = 0; i < arguments.size(); i++) {
                TreePath argumentPath = new TreePath(callPath, arguments.get(i));
                TypeMirror parameter = parameters.get(Math.min(i, last));
                if (method.isVarArgs() && i >= last && parameter.getKind() == TypeKind.ARRAY
                        && !passesVarArgsArray(argumentPath, arguments.size(), parameters.size()))
                    parameter = ((ArrayType) parameter).getComponentType();
                checkConversion(argumentPath, fromType(parameter),
                        "incompatible subtype brand for argument " + (i + 1));
            }
        }

        private boolean passesVarArgsArray(TreePath argumentPath, int arguments, int parameters) {
            TypeMirror type = trees.getTypeMirror(argumentPath);
            return arguments == parameters && type != null
                    && (type.getKind() == TypeKind.ARRAY || type.getKind() == TypeKind.NULL);
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            TreePath path = getCurrentPath();
            Element element = trees.getElement(path);
            if (element instanceof ExecutableElement && element.getKind() == ElementKind.METHOD) {
                ExecutableElement method = (ExecutableElement) element;
                TypeElement owner = (TypeElement) method.getEnclosingElement();
                for (ExecutableElement overridden : overriddenMethods(method, owner)) {
                    checkOverride(path, method, overridden, owner);
                }
            }
            return super.visitMethod(node, unused);
        }

        /* every method in a supertype that 'method' overrides, directly or transitively */
        private List<ExecutableElement> overriddenMethods(ExecutableElement method, TypeElement owner) {
            List<ExecutableElement> overridden = new ArrayList<>();
            Set<Element> visited = new HashSet<>();
            Deque<TypeMirror> pending = new ArrayDeque<>(types.directSupertypes(owner.asType()));
            while (!pending.isEmpty()) {
                TypeMirror supertype = pending.poll();
                Element element = types.asElement(supertype);
                if (!(element instanceof TypeElement) || !visited.add(element))
                    continue;
                for (ExecutableElement candidate : ElementFilter.methodsIn(element.getEnclosedElements())) {
                    if (elements.overrides(method, candidate, owner))
                        overridden.add(candidate);
                }
                pending.addAll(types.directSupertypes(supertype));
            }
            return overridden;
        }

        /* an override must keep every brand of the inherited signature, as seen from 'owner' */
        private void checkOverride(TreePath methodPath, ExecutableElement method,
                                   ExecutableElement overridden, TypeElement owner) {
            MethodTree tree = (MethodTree) methodPath.getLeaf();
            ExecutableType inherited = memberType(owner.asType(), overridden);
            String what = "overriding method must keep the subtype brands of "
                    + overridden.getEnclosingElement().getSimpleName() + "." + overridden.getSimpleName();
            if (tree.getReturnType() != null)
                checkOverrideType(new TreePath(methodPath, tree.getReturnType()), what + " (return)",
                        inherited.getReturnType(), method.getReturnType());
            List<? extends TypeMirror> parameters = inherited.getParameterTypes();
            for (int i = 0; i < parameters.size() && i < tree.getParameters().size(); i++) {
                checkOverrideType(new TreePath(methodPath, tree.getParameters().get(i)),
                        what + " (parameter " + (i + 1) + ")",
                        parameters.get(i), method.getParameters().get(i).asType());
            }
        }

        private void checkOverrideType(TreePath reportPath, String what,
                                       TypeMirror inherited, TypeMirror declared) {
            if (!sameBrands(inherited, declared))
                error(reportPath, what + ": expected '" + describe(fromType(inherited))
                        + "' but found '" + describe(fromType(declared)) + "'");
        }

        @Override
        public Void visitReturn(ReturnTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (node.getExpression() != null)
                checkReturn(new TreePath(path, node.getExpression()), returnType(path));
            return super.visitReturn(node, unused);
        }

        @Override
        public Void visitLambdaExpression(LambdaExpressionTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (node.getBodyKind() == LambdaExpressionTree.BodyKind.EXPRESSION)
                checkReturn(new TreePath(path, node.getBody()), lambdaReturnType(path));
            return super.visitLambdaExpression(node, unused);
        }

        private TypeMirror returnType(TreePath path) {
            for (TreePath current = path.getParentPath(); current != null;
                    current = current.getParentPath()) {
                Tree tree = current.getLeaf();
                if (tree instanceof LambdaExpressionTree)
                    return lambdaReturnType(current);
                if (tree instanceof MethodTree)
                    return methodReturnType(current);
                if (tree instanceof ClassTree)
                    return null;
            }
            return null;
        }

        private TypeMirror methodReturnType(TreePath methodPath) {
            Element element = trees.getElement(methodPath);
            return element instanceof ExecutableElement
                    ? ((ExecutableElement) element).getReturnType()
                    : null;
        }

        private TypeMirror lambdaReturnType(TreePath lambdaPath) {
            TypeMirror type = trees.getTypeMirror(lambdaPath);
            if (type == null || type.getKind() != TypeKind.DECLARED)
                return null;
            DeclaredType functional = (DeclaredType) type;
            TypeElement element = (TypeElement) functional.asElement();
            for (ExecutableElement method : ElementFilter.methodsIn(elements.getAllMembers(element))) {
                if (method.getModifiers().contains(Modifier.ABSTRACT) && !isObjectMethod(method))
                    return memberType(functional, method).getReturnType();
            }
            return null;
        }

        @Override
        public Void visitNewArray(NewArrayTree node, Void unused) {
            TreePath path = getCurrentPath();
            if (node.getInitializers() != null) {
                Typed component = arrayComponent(path);
                for (ExpressionTree initializer : node.getInitializers()) {
                    checkConversion(new TreePath(path, initializer), component,
                            "incompatible subtype brand for array element");
                }
            }
            return super.visitNewArray(node, unused);
        }

        private Typed arrayComponent(TreePath path) {
            NewArrayTree node = (NewArrayTree) path.getLeaf();
            TreePath parentPath = path.getParentPath();
            TypeMirror type;
            if (node.getType() == null && parentPath.getLeaf() instanceof VariableTree)
                type = elementType(parentPath);
            else if (node.getType() == null && parentPath.getLeaf() instanceof NewArrayTree)
                type = arrayComponent(parentPath).type;
            else
                type = trees.getTypeMirror(path);
            if (type == null || type.getKind() != TypeKind.ARRAY)
                return fromType(null);
            Typed component = fromType(((ArrayType) type).getComponentType());
            /* annotations on 'new @A long[]' sit on the tree, not necessarily on the mirror */
            if (component.branded() || component.type.getKind() == TypeKind.ARRAY)
                return component;
            String brand = brandOf(path, node.getAnnotations());
            return brand != null ? new Typed(component.type, brand) : component;
        }

        private TypeMirror elementType(TreePath path) {
            Element element = trees.getElement(path);
            return element != null ? element.asType() : null;
        }

        @Override
        public Void visitEnhancedForLoop(EnhancedForLoopTree node, Void unused) {
            TreePath path = getCurrentPath();
            VariableTree variable = node.getVariable();
            TreePath expressionPath = new TreePath(path, node.getExpression());
            TypeMirror variableType = elementType(new TreePath(path, variable));
            TypeMirror iterated = iteratedType(typedOf(expressionPath).type);
            if (variableType != null && iterated != null)
                checkConversion(expressionPath, fromType(variableType), fromType(iterated), null,
                        "incompatible subtype brand for loop variable");
            return super.visitEnhancedForLoop(node, unused);
        }

        /* the element type of an array or Iterable, with the receiver's type arguments substituted */
        private TypeMirror iteratedType(TypeMirror type) {
            if (type == null)
                return null;
            if (type.getKind() == TypeKind.ARRAY)
                return ((ArrayType) type).getComponentType();
            if (type.getKind() == TypeKind.TYPEVAR)
                return iteratedType(((TypeVariable) type).getUpperBound());
            if (type.getKind() != TypeKind.DECLARED)
                return null;
            TypeMirror iterator = memberType(type, iteratorMethod).getReturnType();
            List<? extends TypeMirror> arguments = ((DeclaredType) iterator).getTypeArguments();
            return arguments.isEmpty() ? null : arguments.get(0);
        }
    }

    private static final class Typed {
        private final TypeMirror type;
        private final String brand;

        Typed(TypeMirror type, String brand) {
            this.type = type;
            this.brand = brand;
        }

        boolean branded() {
            return brand != null;
        }
    }
}
