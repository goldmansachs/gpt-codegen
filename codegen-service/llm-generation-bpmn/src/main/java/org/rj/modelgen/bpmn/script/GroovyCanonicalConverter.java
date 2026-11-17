package org.rj.modelgen.bpmn.script;

import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.expr.*;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariable;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigInteger;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts Groovy between the executable form (direct {@code payload} access) and the canonical form shown to the LLM
 * ({@code getVariable}/{@code setVariable}/{@code getGlobalVariable}). Only variable-access spans are rewritten.
 */
public final class GroovyCanonicalConverter {

    private static final Logger LOG = LoggerFactory.getLogger(GroovyCanonicalConverter.class);

    public static final String PAYLOAD = "payload";
    public static final String GET_VARIABLE = "getVariable";
    public static final String SET_VARIABLE = "setVariable";
    public static final String GET_GLOBAL_VARIABLE = "getGlobalVariable";

    static final String STRING = "String";
    static final String INTEGER = "Integer";
    static final String FLOAT = "Float";
    static final String BOOLEAN = "Boolean";
    static final String OBJECT = "Object";
    static final String ARRAY = "Array";

    private static final Set<String> BOOLEAN_OPERATORS = Set.of("==", "!=", "<", ">", "<=", ">=", "&&", "||", "in", "!in",
            "instanceof", "!instanceof", "==~", "===", "!==");
    private static final Map<String, String> COMPOUND_OPERATORS = Map.ofEntries(
            Map.entry("+=", "+"), Map.entry("-=", "-"), Map.entry("*=", "*"), Map.entry("/=", "/"), Map.entry("%=", "%"),
            Map.entry("**=", "**"), Map.entry("<<=", "<<"), Map.entry(">>=", ">>"), Map.entry(">>>=", ">>>"),
            Map.entry("&=", "&"), Map.entry("|=", "|"), Map.entry("^=", "^"), Map.entry("?=", "?:"));
    private static final Pattern CALL_TEMPLATE = Pattern.compile("^(.+?)\\(\\s*(arg1(?:\\s*,\\s*arg\\d+)*)\\s*\\)$");

    private final Map<String, GlobalPattern> globalsByName = new LinkedHashMap<>();

    public GroovyCanonicalConverter(BpmnGlobalVariableLibrary globalVariableLibrary) {
        if (globalVariableLibrary != null && globalVariableLibrary.getComponents() != null) {
            for (BpmnGlobalVariable variable : globalVariableLibrary.getComponents()) {
                if (variable == null) continue;
                GlobalPattern pattern = GlobalPattern.of(variable);
                if (pattern != null) globalsByName.put(pattern.name(), pattern);
            }
        }
    }

    /** A global variable's {@code resolveValue}; values with arguments must be {@code prefix(arg1, ..., argN)}. */
    record GlobalPattern(String name, String resolveValue, String callPrefix, int argCount) {
        static GlobalPattern of(BpmnGlobalVariable variable) {
            String resolveValue = variable.getResolveValue();
            if (variable.getName() == null || resolveValue == null || resolveValue.isBlank()) return null;
            int argCount = variable.getArguments() == null ? 0 : variable.getArguments().size();
            if (argCount == 0) return new GlobalPattern(variable.getName(), resolveValue, null, 0);

            Matcher matcher = CALL_TEMPLATE.matcher(resolveValue.strip());
            if (matcher.matches()) {
                String[] placeholders = matcher.group(2).split("\\s*,\\s*");
                boolean inOrder = placeholders.length == argCount;
                for (int i = 0; inOrder && i < placeholders.length; i++) {
                    inOrder = placeholders[i].equals("arg" + (i + 1));
                }
                if (inOrder) return new GlobalPattern(variable.getName(), resolveValue, matcher.group(1), argCount);
            }
            LOG.warn("Global variable '{}' resolve value '{}' is not of the form prefix(arg1, ...); it will not be converted", variable.getName(), resolveValue);
            return null;
        }
    }

    public Optional<String> toCanonical(String script) {
        if (script == null || script.isBlank()) return Optional.ofNullable(script);
        return GroovySourceTree.parse(script).flatMap(tree -> {
            SourceEdits edits = new SourceEdits();
            addPayloadEdits(tree, edits);
            addGlobalVariableEdits(tree, edits);
            return edits.apply(script);
        }).filter(GroovyCanonicalConverter::parses);
    }

    /**
     * For text that doesn't parse as Groovy (e.g. JUEL). Only no-argument globals are rewritten: a plain text match
     * can't tell call arguments apart from surrounding JUEL syntax.
     */
    String rewriteGlobalLiteralsInRawText(String text) {
        // Longest first, so runtime.user can't claim the start of a runtime.user.id occurrence.
        List<GlobalPattern> longestFirst = globalsByName.values().stream()
                .filter(global -> global.argCount() == 0)
                .sorted(Comparator.comparingInt((GlobalPattern global) -> global.resolveValue().length()).reversed())
                .toList();
        for (GlobalPattern global : longestFirst) {
            Pattern literal = Pattern.compile("(?<![\\w.$])" + Pattern.quote(global.resolveValue()) + "(?![\\w$])");
            text = literal.matcher(text).replaceAll(Matcher.quoteReplacement(getGlobalVariableCall(global.name())));
        }
        return text;
    }

    private record Chain(VariableExpression root, Expression top, String path) { }

    private void addPayloadEdits(GroovySourceTree tree, SourceEdits edits) {
        for (VariableExpression variable : tree.variables()) {
            if (!PAYLOAD.equals(variable.getName())) continue;
            Chain chain = walkChain(tree, variable);
            if (chain == null) continue;

            int start = tree.startOf(variable);
            int end = tree.endOf(chain.top());
            if (start < 0 || end < start) continue;

            ASTNode context = tree.parentOf(chain.top());
            if (context instanceof BinaryExpression assignment && assignment.getLeftExpression() == chain.top()
                    && !(assignment instanceof DeclarationExpression)) {
                String operator = assignment.getOperation().getText();
                if ("=".equals(operator) || COMPOUND_OPERATORS.containsKey(operator)) {
                    if (addWrite(tree, edits, chain, assignment, start, COMPOUND_OPERATORS.get(operator))) continue;
                }
            }
            String increment = incrementOperator(context);
            if (increment != null) {
                Expression incrementExpression = (Expression) context;
                // A postfix yields the old value but setVariable the new one, so only rewrite it as a statement.
                boolean isPostfix = incrementExpression instanceof PostfixExpression;
                if (!isPostfix || tree.isStatement(incrementExpression)) {
                    int incrementStart = Math.min(start, tree.startOf(incrementExpression));
                    int incrementEnd = Math.max(end, tree.endOf(incrementExpression));
                    String value = getVariableCall(chain.path()) + ("++".equals(increment) ? " + 1" : " - 1");
                    edits.replace(incrementStart, incrementEnd, setVariableCall(chain.path(), value, INTEGER));
                }
                continue;
            }

            String replacement = getVariableCall(chain.path());
            if (context instanceof GStringExpression && start > 0 && tree.text().charAt(start - 1) == '$') {
                replacement = "{" + replacement + "}";
            }
            edits.replace(start, end, replacement);
        }
    }

    /** The property/subscript chain above a {@code payload} reference; method calls stay operations on the value. */
    private static Chain walkChain(GroovySourceTree tree, VariableExpression root) {
        StringBuilder path = new StringBuilder();
        Expression current = root;
        boolean first = true;
        while (true) {
            ASTNode parent = tree.parentOf(current);
            String segment = null;
            if (parent instanceof PropertyExpression property && !(parent instanceof AttributeExpression)
                    && property.getObjectExpression() == current && !property.isSpreadSafe() && (first || !property.isSafe())) {
                String name = propertyName(property.getProperty());
                if (name != null) segment = "." + name;
            } else if (parent instanceof BinaryExpression subscript && subscript.getLeftExpression() == current
                    && "[".equals(subscript.getOperation().getText()) && !subscript.isSafe()) {
                segment = indexSegment(subscript.getRightExpression(), first);
            }
            if (segment == null) break;
            path.append(segment);
            current = (Expression) parent;
            first = false;
        }
        return path.length() == 0 ? null : new Chain(root, current, path.substring(1));
    }

    private static String propertyName(Expression property) {
        if (property instanceof ConstantExpression constant && constant.getValue() instanceof String name && PayloadPath.isIdentifier(name)) {
            return name;
        }
        return null;
    }

    private static String indexSegment(Expression index, boolean directlyOnPayload) {
        if (index instanceof ConstantExpression constant && constant.getValue() instanceof String key) {
            return PayloadPath.isIdentifier(key) ? "." + key : null;
        }
        if (directlyOnPayload) return null;
        if (index instanceof ConstantExpression constant && isInteger(constant.getValue())) {
            return "[" + constant.getValue() + "]";
        }
        if (index instanceof UnaryMinusExpression minus && minus.getExpression() instanceof ConstantExpression constant && isInteger(constant.getValue())) {
            return "[-" + constant.getValue() + "]";
        }
        if (index instanceof VariableExpression variable && !PAYLOAD.equals(variable.getName()) && PayloadPath.isIdentifier(variable.getName())) {
            return "[" + variable.getName() + "]";
        }
        return null;
    }

    private static boolean isInteger(Object value) {
        return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte || value instanceof BigInteger;
    }

    private static String incrementOperator(ASTNode context) {
        String operator = null;
        if (context instanceof PostfixExpression postfix) operator = postfix.getOperation().getText();
        if (context instanceof PrefixExpression prefix) operator = prefix.getOperation().getText();
        return "++".equals(operator) || "--".equals(operator) ? operator : null;
    }

    private boolean addWrite(GroovySourceTree tree, SourceEdits edits, Chain chain, BinaryExpression assignment, int start, String compoundOperator) {
        String text = tree.text();
        int operatorEnd = findToken(text, tree.endOf(chain.top()), assignment.getOperation().getText());
        int end = closingEnd(text, operatorEnd, tree.endOf(assignment));
        if (operatorEnd < 0 || end < operatorEnd) return false;

        Expression value = assignment.getRightExpression();
        String path = chain.path();
        if (compoundOperator == null) {
            edits.replace(start, operatorEnd, SET_VARIABLE + "('" + path + "',");
            edits.insert(end, ", '" + inferType(value) + "')", start);
        } else {
            boolean parenthesize = needsParentheses(value);
            int valueStart = skipInlineWhitespace(text, operatorEnd);
            String type = inferBinaryType(compoundOperator, OBJECT, inferType(value));
            edits.replace(start, valueStart, SET_VARIABLE + "('" + path + "', " + getVariableCall(path) + " " + compoundOperator + " " + (parenthesize ? "(" : ""));
            edits.insert(end, (parenthesize ? ")" : "") + ", '" + type + "')", start);
        }
        return true;
    }

    /** Extends an expression end over closing parentheses that the syntax tree leaves outside the node's span. */
    private static int closingEnd(String text, int from, int end) {
        if (from < 0 || end < 0) return end;
        int open = 0;
        int i = from;
        while (i < end) {
            int skipped = GroovyTokenScanner.skipLiteralOrComment(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == '(') open++;
            else if (c == ')') open--;
            i++;
        }
        int result = end;
        while (open > 0) {
            int next = GroovyTokenScanner.skipWhitespace(text, result);
            if (next >= text.length() || text.charAt(next) != ')') break;
            result = next + 1;
            open--;
        }
        return result;
    }

    private static boolean needsParentheses(Expression value) {
        return !(value instanceof ConstantExpression || value instanceof VariableExpression || value instanceof PropertyExpression
                || value instanceof MethodCallExpression || value instanceof GStringExpression || value instanceof ListExpression
                || value instanceof MapExpression || value instanceof ClosureExpression);
    }

    private void addGlobalVariableEdits(GroovySourceTree tree, SourceEdits edits) {
        if (globalsByName.isEmpty()) return;
        List<Expression> candidates = new ArrayList<>(tree.properties());
        candidates.addAll(tree.methodCalls());
        // Outermost first, so runtime.user.id claims its span before the inner runtime.user can.
        candidates.sort(Comparator.comparingInt(tree::startOf).thenComparing(Comparator.comparingInt(tree::endOf).reversed()));
        List<int[]> replaced = new ArrayList<>();
        for (Expression candidate : candidates) {
            String source = tree.source(candidate);
            if (source == null) continue;
            for (GlobalPattern global : globalsByName.values()) {
                if (global.argCount() == 0 && source.equals(global.resolveValue())) {
                    int start = tree.startOf(candidate);
                    int end = tree.endOf(candidate);
                    if (overlapsAny(replaced, start, end)) break;
                    String replacement = getGlobalVariableCall(global.name());
                    if (tree.parentOf(candidate) instanceof GStringExpression && start > 0 && tree.text().charAt(start - 1) == '$') {
                        replacement = "{" + replacement + "}";
                    }
                    edits.replace(start, end, replacement);
                    replaced.add(new int[]{start, end});
                    break;
                }
                if (global.argCount() > 0 && candidate instanceof MethodCallExpression call && !call.isImplicitThis()
                        && matchesCallPrefix(tree, call, global)) {
                    List<Expression> args = arguments(call);
                    int callStart = tree.startOf(call);
                    int firstStart = tree.startOf(args.get(0));
                    int lastEnd = tree.endOf(args.get(args.size() - 1));
                    int callEnd = tree.endOf(call);
                    if (overlapsAny(replaced, callStart, firstStart) || overlapsAny(replaced, lastEnd, callEnd)) break;
                    edits.replace(callStart, firstStart, GET_GLOBAL_VARIABLE + "('" + global.name() + "', [");
                    edits.replace(lastEnd, callEnd, "])");
                    replaced.add(new int[]{callStart, firstStart});
                    replaced.add(new int[]{lastEnd, callEnd});
                    break;
                }
            }
        }
    }

    private static boolean overlapsAny(List<int[]> ranges, int start, int end) {
        return ranges.stream().anyMatch(range -> start < range[1] && range[0] < end);
    }

    private static boolean matchesCallPrefix(GroovySourceTree tree, MethodCallExpression call, GlobalPattern global) {
        List<Expression> args = arguments(call);
        if (args.size() != global.argCount()) return false;
        String objectSource = tree.source(call.getObjectExpression());
        return objectSource != null && global.callPrefix().equals(objectSource + "." + call.getMethodAsString());
    }

    static List<Expression> arguments(MethodCallExpression call) {
        if (call.getArguments() instanceof TupleExpression tuple) return tuple.getExpressions();
        return List.of(call.getArguments());
    }

    /**
     * Rewrites reads of generated node outputs, given as {@code output name -> executable path} (e.g.
     * {@code reasonCode -> taskCompletionPayload.reasonCode}), to {@code getVariable('reasonCode')}. A longer chain
     * keeps its extra segments: {@code taskCompletionPayload.completionPayload.form} becomes
     * {@code getVariable('completionPayload.form')}.
     */
    public Optional<String> mapGeneratedOutputs(String canonical, Map<String, String> outputPaths) {
        if (canonical == null || canonical.isBlank() || outputPaths.isEmpty()) return Optional.ofNullable(canonical);
        Map<String, String> outputsByPath = new HashMap<>();
        outputPaths.forEach((name, path) -> outputsByPath.put(path, name));
        Set<String> roots = new HashSet<>();
        outputsByPath.keySet().forEach(path -> roots.add(PayloadPath.root(path)));

        return GroovySourceTree.parse(canonical).flatMap(tree -> {
            SourceEdits edits = new SourceEdits();
            for (VariableExpression variable : tree.variables()) {
                if (!roots.contains(variable.getName())) continue;
                List<Expression> chain = new ArrayList<>();
                List<String> segments = new ArrayList<>();
                Expression current = variable;
                while (true) {
                    ASTNode parent = tree.parentOf(current);
                    String segment = null;
                    if (parent instanceof PropertyExpression property && !(parent instanceof AttributeExpression)
                            && property.getObjectExpression() == current && !property.isSpreadSafe() && !property.isSafe()) {
                        String name = propertyName(property.getProperty());
                        if (name != null) segment = "." + name;
                    } else if (parent instanceof BinaryExpression subscript && subscript.getLeftExpression() == current
                            && "[".equals(subscript.getOperation().getText()) && !subscript.isSafe()) {
                        segment = indexSegment(subscript.getRightExpression(), false);
                    }
                    if (segment == null) break;
                    segments.add(segment);
                    current = (Expression) parent;
                    chain.add(current);
                }

                String path = variable.getName();
                String output = outputsByPath.get(path);
                int matchedSegments = output == null ? -1 : 0;
                for (int i = 0; i < segments.size(); i++) {
                    path += segments.get(i);
                    if (outputsByPath.containsKey(path)) {
                        output = outputsByPath.get(path);
                        matchedSegments = i + 1;
                    }
                }
                if (output == null) continue;
                Expression accessed = chain.isEmpty() ? variable : chain.get(chain.size() - 1);
                if (tree.parentOf(accessed) instanceof BinaryExpression assignment && assignment.getLeftExpression() == accessed
                        && ("=".equals(assignment.getOperation().getText()) || COMPOUND_OPERATORS.containsKey(assignment.getOperation().getText()))) {
                    continue;
                }

                StringBuilder canonicalPath = new StringBuilder(output);
                segments.subList(matchedSegments, segments.size()).forEach(canonicalPath::append);
                int start = tree.startOf(variable);
                String replacement = getVariableCall(canonicalPath.toString());
                if (tree.parentOf(accessed) instanceof GStringExpression && start > 0 && tree.text().charAt(start - 1) == '$') {
                    replacement = "{" + replacement + "}";
                }
                edits.replace(start, tree.endOf(accessed), replacement);
            }
            return edits.apply(canonical);
        });
    }

    static String inferType(Expression expression) {
        if (expression instanceof ConstantExpression constant) {
            Object value = constant.getValue();
            if (value instanceof String) return STRING;
            if (value instanceof Boolean) return BOOLEAN;
            if (isInteger(value)) return INTEGER;
            if (value instanceof Number) return FLOAT;
            return OBJECT;
        }
        if (expression instanceof GStringExpression) return STRING;
        if (expression instanceof ListExpression) return ARRAY;
        if (expression instanceof MapExpression) return OBJECT;
        if (expression instanceof NotExpression || expression instanceof BooleanExpression) return BOOLEAN;
        if (expression instanceof UnaryMinusExpression minus) return numericOr(inferType(minus.getExpression()), OBJECT);
        if (expression instanceof UnaryPlusExpression plus) return numericOr(inferType(plus.getExpression()), OBJECT);
        if (expression instanceof CastExpression cast) return castType(cast.getType().getNameWithoutPackage());
        if (expression instanceof BinaryExpression binary && !(binary instanceof DeclarationExpression)) {
            return inferBinaryType(binary.getOperation().getText(), inferType(binary.getLeftExpression()), inferType(binary.getRightExpression()));
        }
        return OBJECT;
    }

    static String inferBinaryType(String operator, String left, String right) {
        if (BOOLEAN_OPERATORS.contains(operator)) return BOOLEAN;
        boolean numeric = isNumeric(left) || isNumeric(right);
        String numericType = FLOAT.equals(left) || FLOAT.equals(right) ? FLOAT : INTEGER;
        return switch (operator) {
            case "+" -> {
                if (STRING.equals(left) || STRING.equals(right)) yield STRING;
                if (ARRAY.equals(left)) yield ARRAY;
                yield numeric ? numericType : OBJECT;
            }
            case "-", "*", "%", "**" -> ARRAY.equals(left) ? ARRAY : numeric ? numericType : OBJECT;
            case "/" -> numeric ? FLOAT : OBJECT;
            case "<<" -> ARRAY.equals(left) ? ARRAY : OBJECT;
            default -> OBJECT;
        };
    }

    private static boolean isNumeric(String type) {
        return INTEGER.equals(type) || FLOAT.equals(type);
    }

    private static String numericOr(String type, String fallback) {
        return isNumeric(type) ? type : fallback;
    }

    private static String castType(String name) {
        return switch (name) {
            case "int", "Integer", "long", "Long", "short", "Short", "BigInteger" -> INTEGER;
            case "double", "Double", "float", "Float", "BigDecimal" -> FLOAT;
            case "boolean", "Boolean" -> BOOLEAN;
            case "String", "GString" -> STRING;
            case "List", "ArrayList", "Set", "Object[]" -> ARRAY;
            default -> OBJECT;
        };
    }

    public String toPayload(String canonical, ReadResolver reads) {
        if (canonical == null || canonical.isBlank()) return canonical;
        ReadResolver resolver = reads == null ? ReadResolver.PAYLOAD : reads;
        Optional<String> converted = GroovySourceTree.parse(canonical).flatMap(tree -> {
            SourceEdits edits = new SourceEdits();
            addCanonicalCallEdits(tree, edits, resolver);
            return edits.apply(canonical);
        }).filter(GroovyCanonicalConverter::parses);
        return converted.orElseGet(() -> new CanonicalCallScanner(this, resolver).convert(canonical));
    }

    public String toPayload(String canonical) {
        return toPayload(canonical, ReadResolver.PAYLOAD);
    }

    private void addCanonicalCallEdits(GroovySourceTree tree, SourceEdits edits, ReadResolver reads) {
        String text = tree.text();
        for (MethodCallExpression call : tree.methodCalls()) {
            if (!call.isImplicitThis()) continue;
            List<Expression> args = arguments(call);
            String method = call.getMethodAsString();
            int callStart = tree.startOf(call);
            int callEnd = tree.endOf(call);
            if (GET_VARIABLE.equals(method) && (args.size() == 1 || args.size() == 2)) {
                String path = normalizePath(stringValue(args.get(0)));
                if (path != null) edits.replace(callStart, callEnd, reads.resolve(path));
            } else if (SET_VARIABLE.equals(method) && (args.size() == 2 || args.size() == 3)) {
                String path = normalizePath(stringValue(args.get(0)));
                // tree.endOf trims a grouping paren around the value, which must survive here, so split lexically.
                int openParen = findToken(text, callStart + method.length(), "(");
                List<int[]> argSpans = openParen < 0 ? List.of() : GroovyTokenScanner.splitArguments(text, openParen, callEnd - 1);
                if (path == null || argSpans.size() != args.size()) continue;
                int commaEnd = argSpans.get(0)[1] + 1;
                int valueEnd = argSpans.get(1)[1];
                boolean wrap = !tree.isStatement(call);
                edits.replace(callStart, commaEnd, (wrap ? "(" : "") + PAYLOAD + "." + path + " =");
                edits.replace(valueEnd, callEnd, wrap ? ")" : "");
            } else if (GET_GLOBAL_VARIABLE.equals(method) && (args.size() == 1 || args.size() == 2)) {
                GlobalPattern global = globalsByName.get(stringValue(args.get(0)));
                if (global == null) continue;
                List<Expression> globalArgs = args.size() == 2 && args.get(1) instanceof ListExpression list ? list.getExpressions() : List.of();
                if (global.argCount() == 0) {
                    edits.replace(callStart, callEnd, global.resolveValue());
                } else if (globalArgs.size() == global.argCount()) {
                    edits.replace(callStart, tree.startOf(globalArgs.get(0)), global.callPrefix() + "(");
                    edits.replace(tree.endOf(globalArgs.get(globalArgs.size() - 1)), callEnd, ")");
                }
            }
        }
    }

    String resolveGlobal(String name, List<String> args) {
        GlobalPattern global = globalsByName.get(name);
        if (global == null) return null;
        if (global.argCount() == 0) return global.resolveValue();
        if (args.size() != global.argCount()) return null;
        return global.callPrefix() + "(" + String.join(", ", args) + ")";
    }

    private static String stringValue(Expression expression) {
        return expression instanceof ConstantExpression constant && constant.getValue() instanceof String value ? value : null;
    }

    /**
     * Strips a redundant {@code payload.} prefix. Invalid paths (e.g. {@code my-var}) yield null, since
     * {@code payload.my-var = ...} would parse as a subtraction.
     */
    static String normalizePath(String path) {
        if (path == null) return null;
        String normalized = path.strip();
        if (normalized.startsWith(PAYLOAD + ".")) normalized = normalized.substring(PAYLOAD.length() + 1);
        return PayloadPath.isValid(normalized) ? normalized : null;
    }

    public List<VariableReference> readReferences(String canonical) {
        return references(canonical).stream().filter(r -> r.type() == null).toList();
    }

    public List<VariableReference> writeReferences(String canonical) {
        return references(canonical).stream().filter(r -> r.type() != null).toList();
    }

    private static final Set<String> MUTATOR_METHODS = Set.of("put", "putAll", "add", "addAll", "remove", "removeAll", "clear", "push", "pop");

    public Set<String> rootsWrittenInPlace(String canonical) {
        if (canonical == null || canonical.isBlank()) return Set.of();
        return GroovySourceTree.parse(canonical).map(tree -> {
            Set<String> roots = new HashSet<>();
            for (MethodCallExpression call : tree.methodCalls()) {
                if (!call.isImplicitThis() || !GET_VARIABLE.equals(call.getMethodAsString())) continue;
                List<Expression> args = arguments(call);
                if (args.isEmpty()) continue;
                String path = normalizePath(stringValue(args.get(0)));
                if (path != null && isMutatedInPlace(tree, call)) roots.add(PayloadPath.root(path));
            }
            return roots;
        }).orElseGet(Set::of);
    }

    private static boolean isMutatedInPlace(GroovySourceTree tree, Expression value) {
        ASTNode parent = tree.parentOf(value);
        if (parent instanceof MethodCallExpression call && call.getObjectExpression() == value) {
            return MUTATOR_METHODS.contains(call.getMethodAsString());
        }
        if (parent instanceof BinaryExpression leftShift && leftShift.getLeftExpression() == value
                && "<<".equals(leftShift.getOperation().getText())) {
            return true;
        }
        Expression accessor = null;
        if (parent instanceof PropertyExpression property && !(parent instanceof AttributeExpression) && property.getObjectExpression() == value) {
            accessor = property;
        } else if (parent instanceof BinaryExpression subscript && subscript.getLeftExpression() == value
                && "[".equals(subscript.getOperation().getText())) {
            accessor = subscript;
        }
        if (accessor == null) return false;
        ASTNode grandparent = tree.parentOf(accessor);
        return grandparent instanceof BinaryExpression assignment && assignment.getLeftExpression() == accessor
                && ("=".equals(assignment.getOperation().getText()) || COMPOUND_OPERATORS.containsKey(assignment.getOperation().getText()));
    }

    public List<VariableReference> references(String canonical) {
        if (canonical == null || canonical.isBlank()) return List.of();
        return GroovySourceTree.parse(canonical)
                .map(GroovyCanonicalConverter::references)
                .orElseGet(() -> new CanonicalCallScanner(this, ReadResolver.PAYLOAD).references(canonical));
    }

    /** {@link #references} for literal text (e.g. a CONSTANT value), where every call counts wherever it appears. */
    public List<VariableReference> literalReferences(String text) {
        if (text == null || text.isBlank()) return List.of();
        return new CanonicalCallScanner(this, ReadResolver.PAYLOAD).literalReferences(text);
    }

    private static List<VariableReference> references(GroovySourceTree tree) {
        List<MethodCallExpression> calls = new ArrayList<>(tree.methodCalls());
        calls.sort(Comparator.comparingInt(tree::startOf));
        List<VariableReference> references = new ArrayList<>();
        for (MethodCallExpression call : calls) {
            if (!call.isImplicitThis()) continue;
            List<Expression> args = arguments(call);
            if (args.isEmpty()) continue;
            String path = normalizePath(stringValue(args.get(0)));
            if (path == null) continue;
            if (GET_VARIABLE.equals(call.getMethodAsString()) && args.size() <= 2) {
                references.add(VariableReference.read(path, args.size() == 2 ? stringValue(args.get(1)) : null));
            } else if (SET_VARIABLE.equals(call.getMethodAsString()) && (args.size() == 2 || args.size() == 3)) {
                String type = args.size() == 3 ? stringValue(args.get(2)) : null;
                references.add(VariableReference.write(path, type == null ? OBJECT : type));
            }
        }
        return references;
    }

    /** Global variable names used via {@code getGlobalVariable}, with their argument counts (-1 if not a list). */
    public List<Map.Entry<String, Integer>> globalVariableReferences(String canonical) {
        if (canonical == null || canonical.isBlank()) return List.of();
        return GroovySourceTree.parse(canonical).map(tree -> {
            List<Map.Entry<String, Integer>> globals = new ArrayList<>();
            for (MethodCallExpression call : tree.methodCalls()) {
                if (!call.isImplicitThis() || !GET_GLOBAL_VARIABLE.equals(call.getMethodAsString())) continue;
                List<Expression> args = arguments(call);
                String name = args.isEmpty() ? null : stringValue(args.get(0));
                if (name == null) continue;
                int count = args.size() < 2 ? 0 : args.get(1) instanceof ListExpression list ? list.getExpressions().size() : -1;
                globals.add(Map.entry(name, count));
            }
            return globals;
        }).orElseGet(() -> new CanonicalCallScanner(this, ReadResolver.PAYLOAD).globalReferences(canonical));
    }

    public List<Map.Entry<String, Integer>> literalGlobalVariableReferences(String text) {
        if (text == null || text.isBlank()) return List.of();
        return new CanonicalCallScanner(this, ReadResolver.PAYLOAD).literalGlobalReferences(text);
    }

    public static boolean parses(String script) {
        return GroovySourceTree.parse(script).isPresent();
    }

    static String getVariableCall(String path) {
        return GET_VARIABLE + "('" + path + "')";
    }

    static String setVariableCall(String path, String value, String type) {
        return SET_VARIABLE + "('" + path + "', " + value + ", '" + type + "')";
    }

    static String getGlobalVariableCall(String name) {
        return GET_GLOBAL_VARIABLE + "('" + name + "', [])";
    }

    /** Index just past {@code token}, found after skipping whitespace and comments from {@code from}; -1 if absent. */
    static int findToken(String text, int from, String token) {
        if (from < 0) return -1;
        int i = from;
        while (i < text.length()) {
            int afterWhitespace = GroovyTokenScanner.skipWhitespace(text, i);
            if (afterWhitespace != i) {
                i = afterWhitespace;
                continue;
            }
            if (text.startsWith("//", i) || text.startsWith("/*", i)) {
                i = GroovyTokenScanner.skipLiteralOrComment(text, i);
                continue;
            }
            return text.startsWith(token, i) ? i + token.length() : -1;
        }
        return -1;
    }

    private static int skipInlineWhitespace(String text, int i) {
        while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) i++;
        return i;
    }
}
