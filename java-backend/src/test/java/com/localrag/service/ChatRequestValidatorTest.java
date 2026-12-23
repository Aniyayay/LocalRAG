package com.localrag.service;

import com.localrag.service.exception.ChatValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S3：问答参数校验与规范化单元测试（纯内存，无 Spring 上下文、无数据库、无 HTTP）。
 *
 * <p>覆盖 S1 冻结契约：question（1～1000，strip 后）、conversationId（strip → 校验 → normalized，
 * 1～64，{@code [A-Za-z0-9_-]}，POST/GET 共用）、topK（默认 5，1～20）、candidateK（默认 20，
 * 1～100，{@code >= topK}）、校验顺序与错误消息。</p>
 *
 * <p>由于本类不加载 Spring 上下文也不注入任何依赖，它本身即证明校验逻辑不访问数据库、
 * 不调用 Python Client（§F 调用隔离）。</p>
 */
class ChatRequestValidatorTest {

    private final ChatRequestValidator validator = new ChatRequestValidator();

    private static String repeat(char ch, int count) {
        return String.valueOf(ch).repeat(count);
    }

    // ---------- A. question ----------

    @Test
    void nullQuestionIsRejected() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validateQuestion(null));
        assertEquals("问题不能为空", ex.getMessage());
    }

    @Test
    void emptyQuestionIsRejected() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validateQuestion(""));
        assertEquals("问题不能为空", ex.getMessage());
    }

    @Test
    void whitespaceOnlyQuestionIsRejected() {
        for (String blank : new String[]{" ", "\t", "\n", "  \t\n  ", "\u3000"}) {
            ChatValidationException ex = assertThrows(ChatValidationException.class,
                    () -> validator.validateQuestion(blank), "应拒绝全空白问题: [" + blank + "]");
            assertEquals("问题不能为空", ex.getMessage());
        }
    }

    @Test
    void normalQuestionPasses() {
        assertDoesNotThrow(() -> validator.validateQuestion("什么是检索增强生成？"));
    }

    @Test
    void questionWithSurroundingWhitespacePasses() {
        assertDoesNotThrow(() -> validator.validateQuestion("   检索增强生成是什么   "));
    }

    @Test
    void questionOfExactlyMaxLengthPasses() {
        assertDoesNotThrow(() -> validator.validateQuestion(repeat('a', 1000)));
        assertDoesNotThrow(() -> validator.validateQuestion(repeat('中', 1000)));
    }

    @Test
    void questionOverMaxLengthIsRejected() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validateQuestion(repeat('a', 1001)));
        assertEquals("问题长度不能超过 1000 个字符", ex.getMessage());
    }

    @Test
    void chineseQuestionLengthBoundary() {
        assertDoesNotThrow(() -> validator.validateQuestion(repeat('问', 1000)));
        assertThrows(ChatValidationException.class,
                () -> validator.validateQuestion(repeat('问', 1001)));
        // 前后空白不计入长度：999 个字符 + 两端空白 → 通过
        assertDoesNotThrow(() -> validator.validateQuestion("  " + repeat('问', 999) + "  "));
        // 1000 个字符 + 两端空白 → strip 后仍为 1000 → 通过（不得把空白算进长度）
        assertDoesNotThrow(() -> validator.validateQuestion("  " + repeat('问', 1000) + "  "));
    }

    @Test
    void questionIsNotTrimmedByValidator() {
        // 校验器只校验、不改写：这里验证"能通过"，改写与否由业务层决定（S4）
        String question = "  原始问题  ";
        assertDoesNotThrow(() -> validator.validateQuestion(question));
        assertEquals("  原始问题  ", question);
    }

    // ---------- B. conversationId ----------

    @Test
    void nullConversationIdIsAllowedForPostAndRejectedForGet() {
        assertNull(validator.normalizeConversationId(null, false), "POST 场景 null 应放行并返回 null");

        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.normalizeConversationId(null, true));
        assertEquals("conversationId 不能为空", ex.getMessage());
    }

    @Test
    void normalAsciiConversationIdPassesAndIsReturned() {
        assertEquals("conv-123_ABC", validator.normalizeConversationId("conv-123_ABC", false));
        assertEquals("conv-123_ABC", validator.normalizeConversationId("conv-123_ABC", true));
    }

    @Test
    void surroundingWhitespaceIsStrippedAndNormalizedValueIsReturned() {
        String raw = "   conv-abc   ";
        String normalized = validator.normalizeConversationId(raw, true);

        assertEquals("conv-abc", normalized, "必须返回规范化（strip 后）的值");
        assertTrue(!normalized.equals(raw), "返回值不应等于含空白的原始值");
    }

    @Test
    void singleCharConversationIdPasses() {
        assertEquals("a", validator.normalizeConversationId("a", true));
    }

    @Test
    void maxLengthConversationIdPasses() {
        String id = repeat('a', 64);
        assertEquals(id, validator.normalizeConversationId(id, true));
    }

    @Test
    void overMaxLengthConversationIdIsRejected() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.normalizeConversationId(repeat('a', 65), true));
        assertEquals("conversationId 不合法", ex.getMessage());
    }

    @Test
    void emptyConversationIdIsRejectedForBothScenarios() {
        for (boolean required : new boolean[]{true, false}) {
            assertEquals("conversationId 不能为空",
                    assertThrows(ChatValidationException.class,
                            () -> validator.normalizeConversationId("", required)).getMessage());
        }
    }

    @Test
    void whitespaceOnlyConversationIdIsRejectedForBothScenarios() {
        for (boolean required : new boolean[]{true, false}) {
            assertEquals("conversationId 不能为空",
                    assertThrows(ChatValidationException.class,
                            () -> validator.normalizeConversationId("   ", required)).getMessage(),
                    "显式传入空白不得被当作未提供（required=" + required + "）");
        }
    }

    @Test
    void illegalCharactersAreRejected() {
        for (String illegal : new String[]{"conv$1", "conv.1", "conv 1", "conv/1", "conv@1", "conv#1"}) {
            assertThrows(ChatValidationException.class,
                    () -> validator.normalizeConversationId(illegal, true),
                    "应拒绝非法字符: " + illegal);
        }
    }

    @Test
    void chineseConversationIdIsRejected() {
        assertThrows(ChatValidationException.class,
                () -> validator.normalizeConversationId("会话标识", true));
    }

    @Test
    void newlineAndTabWhitespaceIsStrippedNotRejected() {
        assertEquals("conv-x", validator.normalizeConversationId("\n\t conv-x \t\n", true));
        assertEquals("conv-x", validator.normalizeConversationId("\nconv-x", false));
    }

    @Test
    void postAndGetShareSameNormalization() {
        String raw = "  Conv-1_a  ";
        assertEquals(validator.normalizeConversationId(raw, false),
                validator.normalizeConversationId(raw, true),
                "POST（required=false）与 GET（required=true）必须得到同一规范化结果");

        // 同一非法输入在两个场景都必须被拒绝，且用同一规则
        for (String illegal : new String[]{"conv$x", repeat('a', 65), "中文"}) {
            assertThrows(ChatValidationException.class,
                    () -> validator.normalizeConversationId(illegal, false));
            assertThrows(ChatValidationException.class,
                    () -> validator.normalizeConversationId(illegal, true));
        }
    }

    // ---------- C. topK ----------

    @Test
    void topKDefaultsToFive() {
        assertEquals(5, validator.resolveTopK(null));
    }

    @Test
    void topKBoundariesPass() {
        assertEquals(1, validator.resolveTopK(1));
        assertEquals(20, validator.resolveTopK(20));
    }

    @Test
    void topKOutOfRangeIsRejected() {
        for (int illegal : new int[]{0, -1, 21, 100}) {
            ChatValidationException ex = assertThrows(ChatValidationException.class,
                    () -> validator.resolveTopK(illegal), "topK 应被拒绝: " + illegal);
            assertEquals("topK 必须在 1~20 之间", ex.getMessage());
        }
    }

    // ---------- D. candidateK ----------

    @Test
    void candidateKDefaultsToTwenty() {
        assertEquals(20, validator.resolveCandidateK(null, 5));
    }

    @Test
    void candidateKBoundariesPass() {
        assertEquals(1, validator.resolveCandidateK(1, 1));
        assertEquals(100, validator.resolveCandidateK(100, 20));
    }

    @Test
    void candidateKOutOfRangeIsRejected() {
        for (int illegal : new int[]{0, -1, 101}) {
            ChatValidationException ex = assertThrows(ChatValidationException.class,
                    () -> validator.resolveCandidateK(illegal, 5), "candidateK 应被拒绝: " + illegal);
            assertEquals("candidateK 必须在 1~100 之间", ex.getMessage());
        }
    }

    @Test
    void candidateKLessThanTopKIsRejected() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.resolveCandidateK(5, 10));
        assertEquals("candidateK 必须大于或等于 topK", ex.getMessage());
    }

    @Test
    void candidateKEqualToTopKPasses() {
        assertEquals(10, validator.resolveCandidateK(10, 10));
    }

    @Test
    void candidateKGreaterThanTopKPasses() {
        assertEquals(30, validator.resolveCandidateK(30, 10));
    }

    // ---------- 校验顺序 ----------

    @Test
    void questionIsValidatedBeforeConversationId() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validate("   ", "conv$x", 0, 0));
        assertEquals("问题不能为空", ex.getMessage(), "question 应最先校验");
    }

    @Test
    void conversationIdIsValidatedBeforeTopK() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validate("正常问题", "conv$x", 0, 0));
        assertEquals("conversationId 不合法", ex.getMessage(), "conversationId 应先于 topK 校验");
    }

    @Test
    void topKIsValidatedBeforeCandidateK() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> validator.validate("正常问题", "conv-1", 0, 0));
        assertEquals("topK 必须在 1~20 之间", ex.getMessage(), "topK 应先于 candidateK 校验");
    }

    @Test
    void validRequestProducesNormalizedParams() {
        ChatRequestValidator.Params params = validator.validate(
                "  什么是 RAG？ ", "  conv-9 ", null, null);

        assertEquals("conv-9", params.conversationId(), "Params 必须携带规范化值");
        assertEquals(5, params.topK());
        assertEquals(20, params.candidateK());
    }

    @Test
    void paramsCarryUserProvidedValues() {
        ChatRequestValidator.Params params = validator.validate(
                "问题", "conv-1", 3, 15);

        assertEquals("conv-1", params.conversationId());
        assertEquals(3, params.topK());
        assertEquals(15, params.candidateK());
    }

    @Test
    void missingConversationIdYieldsNullForCallerToGenerate() {
        ChatRequestValidator.Params params = validator.validate("问题", null, null, null);
        assertNull(params.conversationId(), "未提供会话标识时应为 null，由业务层生成 UUID");
    }

    // ---------- F. 调用隔离 ----------

    @Test
    void validatorHasNoCollaborators() {
        // 校验器为无依赖组件：构造器无参数、没有任何实例字段（全部字段均为 static final 常量），
        // 因此不存在可注入的 Repository / Python Client。该断言与"本测试类不加载 Spring 上下文"
        // 共同证明校验逻辑不访问数据库、不调用 Python。
        assertEquals(0, ChatRequestValidator.class.getDeclaredConstructors()[0].getParameterCount());
        long instanceFields = java.util.Arrays.stream(ChatRequestValidator.class.getDeclaredFields())
                .filter(field -> !java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                .count();
        assertEquals(0, instanceFields, "校验器不应持有任何实例字段（无协作对象）");
    }

    @Test
    void validationFailurePreventsParamsCreation() {
        // 校验失败时不可能拿到 Params，调用方无法继续后续业务（Repository/Python 调用）
        assertThrows(ChatValidationException.class,
                () -> validator.validate(null, null, null, null));
    }
}
