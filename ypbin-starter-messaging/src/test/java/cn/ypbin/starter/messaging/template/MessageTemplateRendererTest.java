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
package cn.ypbin.starter.messaging.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link MessageTemplateRenderer} 单元测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class MessageTemplateRendererTest {

    private final MessageTemplateRenderer renderer = new MessageTemplateRenderer();

    @Test
    void shouldReplaceAllPlaceholders() {
        String rendered = renderer.render("您的验证码是 {code}，{minutes} 分钟内有效。",
            Map.of("code", "123456", "minutes", 5));

        assertThat(rendered).isEqualTo("您的验证码是 123456，5 分钟内有效。");
    }

    @Test
    void shouldReplaceSamePlaceholderEverywhere() {
        String rendered = renderer.render("{name}-{name}", Map.of("name", "x"));

        assertThat(rendered).isEqualTo("x-x");
    }

    /**
     * 未命中的占位符必须原样保留。
     *
     * <p>若静默替换成空串，模板少传一个参数就会发出「您的订单 已发货」这种语义错误但看起来正常的消息，
     * 且在日志里查不出任何线索。保留原样让问题在表情上就可疑、也便于按 {@code {xxx}} 检索。</p>
     */
    @Test
    void shouldKeepUnmatchedPlaceholderAsIs() {
        String rendered = renderer.render("hello {known}, bye {unknown}", Map.of("known", "A"));

        assertThat(rendered).isEqualTo("hello A, bye {unknown}");
    }

    @Test
    void shouldReturnTemplateUnchangedWhenParamsMissing() {
        assertThat(renderer.render("plain {x}", null)).isEqualTo("plain {x}");
        assertThat(renderer.render("plain {x}", Map.of())).isEqualTo("plain {x}");
    }

    @Test
    void shouldHandleTemplateWithoutPlaceholder() {
        assertThat(renderer.render("no placeholder", Map.of("x", "1"))).isEqualTo("no placeholder");
        assertThat(renderer.render("", Map.of("x", "1"))).isEmpty();
    }

    @Test
    void shouldNotTreatSingleBracesOrEmptyKeyAsPlaceholder() {
        // 只有成对的 {key} 才算占位符；{}（空 key）不匹配，避免「模板里的 JSON 片段被吃掉」
        assertThat(renderer.render("{ } {a} } {", Map.of("a", "A"))).isEqualTo("{ } A } {");
        assertThat(renderer.render("{}", Map.of("", "boom"))).isEqualTo("{}");
    }

    @Test
    void shouldRejectNullTemplate() {
        assertThatThrownBy(() -> renderer.render(null, Map.of("a", "b")))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldEscapeHtmlSpecialCharacters() {
        String escaped = renderer.escape("<script>alert('x\"&')</script>");

        assertThat(escaped).isEqualTo("&lt;script&gt;alert(&#x27;x&quot;&amp;&#x27;)&lt;/script&gt;");
    }

    @Test
    void escapeShouldKeepPlainTextAsIs() {
        assertThat(renderer.escape("正常文本 123 abc")).isEqualTo("正常文本 123 abc");
        assertThat(renderer.escape(null)).isEqualTo("null");
        assertThat(renderer.escape(42)).isEqualTo("42");
    }

    /**
     * 端到端语义：HTML 邮件场景必须「先转义、再渲染」，否则用户可控昵称里的标签会直达邮件客户端。
     */
    @Test
    void escapedValueShouldNotInjectHtmlIntoRenderedTemplate() {
        String template = "<p>您好，{nickname}</p>";
        String nickname = "<img src=x onerror=alert(1)>";

        String rendered = renderer.render(template, Map.of("nickname", renderer.escape(nickname)));

        assertThat(rendered).isEqualTo("<p>您好，&lt;img src=x onerror=alert(1)&gt;</p>");
    }
}
