package org.rj.modelgen.bpmn.script;

import org.codehaus.groovy.ast.*;
import org.codehaus.groovy.ast.expr.*;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.Statement;

import java.util.*;

/**
 * A parsed Groovy script with exact source offsets and parent links. Groovy 3 records only the element's own span for
 * nodes inside a chain (the {@code .b} of {@code a.b.c} starts at the dot), so {@link #startOf} uses the leftmost node.
 */
final class GroovySourceTree {

    private final String text;
    private final int[] lineStarts;
    private final Map<ASTNode, ASTNode> parents = new IdentityHashMap<>();
    private final Set<Expression> statementExpressions = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<VariableExpression> variables = new ArrayList<>();
    private final List<PropertyExpression> properties = new ArrayList<>();
    private final List<MethodCallExpression> methodCalls = new ArrayList<>();

    private GroovySourceTree(String text) {
        this.text = text;
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') starts.add(i + 1);
        }
        this.lineStarts = starts.stream().mapToInt(Integer::intValue).toArray();
    }

    static Optional<GroovySourceTree> parse(String text) {
        if (text == null) return Optional.empty();
        try {
            GroovySourceTree tree = new GroovySourceTree(text);
            tree.index(SafeGroovyCompiler.parse(text));
            return Optional.of(tree);
        } catch (Exception | LinkageError e) {
            return Optional.empty();
        }
    }

    String text() {
        return text;
    }

    List<VariableExpression> variables() {
        return variables;
    }

    List<PropertyExpression> properties() {
        return properties;
    }

    List<MethodCallExpression> methodCalls() {
        return methodCalls;
    }

    ASTNode parentOf(ASTNode node) {
        return parents.get(node);
    }

    boolean isStatement(Expression expression) {
        return statementExpressions.contains(expression);
    }

    int startOf(ASTNode node) {
        int start = node instanceof MethodCallExpression call && call.isImplicitThis() ? implicitCallStart(call) : ownStart(node);
        ASTNode leftmost = leftmostChild(node);
        if (leftmost != null) {
            int childStart = startOf(leftmost);
            if (childStart >= 0 && (start < 0 || childStart < start)) start = childStart;
        }
        return start;
    }

    /**
     * Groovy folds a redundant grouping paren around a node into its reported end (and, for implicit calls, its
     * start), so unmatched trailing {@code )} are trimmed off.
     */
    int endOf(ASTNode node) {
        if (node.getLastLineNumber() < 1 || node.getLastColumnNumber() < 1) return -1;
        int end = offset(node.getLastLineNumber(), node.getLastColumnNumber());
        int start = leftmostLeafStart(node);
        return start >= 0 ? trimExcessClosingParens(start, end) : end;
    }

    /**
     * Like {@link #startOf}, but ignores a paren-corrupted {@code ownStart} when a leftmost child exists, which would
     * hide the imbalance {@link #trimExcessClosingParens} detects.
     */
    private int leftmostLeafStart(ASTNode node) {
        ASTNode leftmost = leftmostChild(node);
        if (leftmost != null) return leftmostLeafStart(leftmost);
        return node instanceof MethodCallExpression call && call.isImplicitThis() ? implicitCallStart(call) : ownStart(node);
    }

    private int trimExcessClosingParens(int start, int end) {
        int balance = 0;
        int i = start;
        while (i < end) {
            int skipped = GroovyTokenScanner.skipLiteralOrComment(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == '(') balance++;
            else if (c == ')') balance--;
            i++;
        }
        int result = end;
        while (balance < 0 && result > start && text.charAt(result - 1) == ')') {
            result--;
            balance++;
        }
        return result;
    }

    String source(ASTNode node) {
        int start = startOf(node);
        int end = endOf(node);
        return start < 0 || end < start ? null : text.substring(start, end);
    }

    /** Calls without a receiver inside a chain record their span from the opening parenthesis; find the method name. */
    private int implicitCallStart(MethodCallExpression call) {
        int own = ownStart(call);
        String name = call.getMethodAsString();
        if (own >= 0 && name != null && text.startsWith(name, own)) return own;
        int open = ownStart(call.getArguments());
        if (open < 0 || name == null) return own;
        int end = open;
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        int start = end - name.length();
        return start >= 0 && text.startsWith(name, start) ? start : own;
    }

    private int ownStart(ASTNode node) {
        if (node.getLineNumber() < 1 || node.getColumnNumber() < 1) return -1;
        return offset(node.getLineNumber(), node.getColumnNumber());
    }

    /** Groovy columns count code points; convert to a UTF-16 index so supplementary characters don't shift offsets. */
    private int offset(int line, int column) {
        if (line - 1 >= lineStarts.length) return text.length();
        int lineStart = lineStarts[line - 1];
        int lineEnd = line < lineStarts.length ? lineStarts[line] : text.length();
        int codePoints = Math.min(column - 1, text.codePointCount(lineStart, lineEnd));
        return text.offsetByCodePoints(lineStart, codePoints);
    }

    private static ASTNode leftmostChild(ASTNode node) {
        if (node instanceof PropertyExpression pe) return pe.getObjectExpression();
        if (node instanceof MethodCallExpression mce && !mce.isImplicitThis()) return mce.getObjectExpression();
        if (node instanceof BinaryExpression be) return be.getLeftExpression();
        if (node instanceof PostfixExpression pe) return pe.getExpression();
        if (node instanceof TernaryExpression te) return te.getBooleanExpression().getExpression();
        if (node instanceof BooleanExpression be) return be.getExpression();
        if (node instanceof MethodPointerExpression mpe) return mpe.getExpression();
        return null;
    }

    private void index(ModuleNode module) {
        Indexer indexer = new Indexer();
        module.getStatementBlock().visit(indexer);
        for (MethodNode method : module.getMethods()) {
            visitMethod(method, indexer);
        }
        for (ClassNode classNode : module.getClasses()) {
            if (classNode.isScript()) continue;
            classNode.getMethods().forEach(m -> visitMethod(m, indexer));
            classNode.getDeclaredConstructors().forEach(c -> visitMethod(c, indexer));
            for (FieldNode field : classNode.getFields()) {
                if (field.getInitialExpression() != null) field.getInitialExpression().visit(indexer);
            }
            for (Statement statement : classNode.getObjectInitializerStatements()) {
                statement.visit(indexer);
            }
        }
    }

    private static void visitMethod(MethodNode method, Indexer indexer) {
        if (method.getCode() != null) method.getCode().visit(indexer);
        for (Parameter parameter : method.getParameters()) {
            if (parameter.hasInitialExpression()) parameter.getInitialExpression().visit(indexer);
        }
    }

    private final class Indexer extends CodeVisitorSupport {

        // Elvis (a ?: b) reuses one expression for condition and true branch, so the default visitor walks it twice.
        private final Set<ASTNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        private boolean firstVisit(ASTNode node) {
            return visited.add(node);
        }

        private void link(ASTNode child, ASTNode parent) {
            if (child != null) parents.put(child, parent);
        }

        @Override
        public void visitExpressionStatement(ExpressionStatement statement) {
            statementExpressions.add(statement.getExpression());
            super.visitExpressionStatement(statement);
        }

        @Override
        public void visitVariableExpression(VariableExpression expression) {
            if (!firstVisit(expression)) return;
            variables.add(expression);
            super.visitVariableExpression(expression);
        }

        @Override
        public void visitPropertyExpression(PropertyExpression expression) {
            if (!firstVisit(expression)) return;
            properties.add(expression);
            link(expression.getObjectExpression(), expression);
            super.visitPropertyExpression(expression);
        }

        @Override
        public void visitAttributeExpression(AttributeExpression expression) {
            if (!firstVisit(expression)) return;
            link(expression.getObjectExpression(), expression);
            super.visitAttributeExpression(expression);
        }

        @Override
        public void visitMethodCallExpression(MethodCallExpression call) {
            if (!firstVisit(call)) return;
            methodCalls.add(call);
            link(call.getObjectExpression(), call);
            link(call.getArguments(), call);
            super.visitMethodCallExpression(call);
        }

        @Override
        public void visitBinaryExpression(BinaryExpression expression) {
            if (!firstVisit(expression)) return;
            link(expression.getLeftExpression(), expression);
            link(expression.getRightExpression(), expression);
            super.visitBinaryExpression(expression);
        }

        @Override
        public void visitPostfixExpression(PostfixExpression expression) {
            if (!firstVisit(expression)) return;
            link(expression.getExpression(), expression);
            super.visitPostfixExpression(expression);
        }

        @Override
        public void visitPrefixExpression(PrefixExpression expression) {
            if (!firstVisit(expression)) return;
            link(expression.getExpression(), expression);
            super.visitPrefixExpression(expression);
        }

        @Override
        public void visitGStringExpression(GStringExpression expression) {
            if (!firstVisit(expression)) return;
            expression.getValues().forEach(value -> link(value, expression));
            super.visitGStringExpression(expression);
        }
    }
}
