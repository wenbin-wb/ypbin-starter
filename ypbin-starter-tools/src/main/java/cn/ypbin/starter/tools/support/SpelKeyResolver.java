/*
 * Copyright (c) 2024-present ypbin-starter authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cn.ypbin.starter.tools.support;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

/**
 * SpEL 键解析工具。
 *
 * <p>供限流、幂等等注解共享：将 key 表达式在方法入参上下文中求值。若表达式不含 SpEL
 * 特征（{@code #} / {@code T(}），则原样返回作为静态键。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public final class SpelKeyResolver {

    private static final ExpressionParser PARSER = new SpelExpressionParser();
    private static final ParameterNameDiscoverer NAME_DISCOVERER = new DefaultParameterNameDiscoverer();

    /** 表达式 → 已解析 AST 缓存。key 来自注解上的有限表达式集，不会无限增长；Expression 线程安全 */
    private static final Map<String, Expression> EXPRESSION_CACHE = new ConcurrentHashMap<>();

    /** SpEL 变量引用（#id / #p0 / #a0） */
    private static final Pattern SPEL_VARIABLE = Pattern.compile("#[A-Za-z_][A-Za-z0-9_]*");

    /** SpEL 类型引用（T(...)） */
    private static final Pattern SPEL_TYPE_REF = Pattern.compile("\\bT\\(");

    private SpelKeyResolver() {
    }

    /**
     * 解析键表达式。
     *
     * @param expression 键（可能是 SpEL，也可能是静态字符串）
     * @param method     目标方法
     * @param args       方法入参
     * @return 求值后的键
     */
    public static String resolve(String expression, Method method, Object[] args) {
        if (expression == null || expression.isBlank()) {
            return expression;
        }
        if (!isSpel(expression)) {
            return expression;
        }
        StandardEvaluationContext context = new StandardEvaluationContext();
        String[] paramNames = NAME_DISCOVERER.getParameterNames(method);
        Object[] arguments = args == null ? new Object[0] : args;
        for (int i = 0; i < arguments.length; i++) {
            // 位置参数别名：宿主未开启 -parameters（拿不到真实参数名）时仍可写 #p0 / #a0
            context.setVariable("p" + i, arguments[i]);
            context.setVariable("a" + i, arguments[i]);
            if (paramNames != null && i < paramNames.length) {
                context.setVariable(paramNames[i], arguments[i]);
            }
        }
        Expression exp = EXPRESSION_CACHE.computeIfAbsent(expression, PARSER::parseExpression);
        Object value = exp.getValue(context);
        return String.valueOf(value);
    }

    /**
     * 判定哪些键需要按 SpEL 求值。
     *
     * <p>静态键里带 {@code #} 是合法写法（如 {@code order#create}），不能一律按 {@code contains("#")}
     * 判定否则会被送进解析器并抛 {@code SpelParseException}；但混合表达式（如
     * {@code 'order:' + #id}、{@code concat('x', #a0)}）必须以 SpEL 求值，否则所有请求会共用同一静态键。
     * 这里仅对「含 #变量/T( 且带引号、运算符或括号等表达式特征」的写法按 SpEL 处理。</p>
     *
     * @param key 注解上的键
     * @return 是否按 SpEL 求值
     */
    private static boolean isSpel(String key) {
        if (key.startsWith("#") || key.startsWith("T(") || key.startsWith("'") || key.startsWith("(")) {
            return true;
        }
        if (!SPEL_VARIABLE.matcher(key).find() && !SPEL_TYPE_REF.matcher(key).find()) {
            return false;
        }
        return key.indexOf('\'') >= 0 || key.indexOf('"') >= 0 || key.indexOf('+') >= 0
            || key.indexOf('(') >= 0 || key.indexOf('?') >= 0 || key.indexOf(' ') >= 0;
    }
}
