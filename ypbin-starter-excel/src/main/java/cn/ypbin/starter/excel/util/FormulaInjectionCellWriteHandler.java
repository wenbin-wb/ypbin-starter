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
package cn.ypbin.starter.excel.util;

import org.apache.fesod.sheet.enums.CellDataTypeEnum;
import org.apache.fesod.sheet.metadata.data.WriteCellData;
import org.apache.fesod.sheet.write.handler.CellWriteHandler;
import org.apache.fesod.sheet.write.handler.context.CellWriteHandlerContext;

/**
 * 公式注入中和写处理器：以危险首字符开头的**文本**单元格前置单引号。
 *
 * <p><b>口径与 {@code cn.ypbin.starter.tools.csv.CsvUtils} 完全一致</b>（同一组危险首字符
 * {@code = + - @ TAB CR}、同一个中和前缀 {@code '}）：一处导出策略、两份实现会立刻漂移，
 * 宿主从 CSV 换成 Excel 导出时安全边界不能变。</p>
 *
 * <p><b>为什么只处理文本</b>：</p>
 * <ul>
 *   <li>数值（{@code -1}）、日期、布尔、公式单元格由 Fesod 自己的类型写出，加前缀会把 {@code -1}
 *       变成文本 {@code '-1}，属于误伤；故按 {@link CellDataTypeEnum} 判定，只改 {@code STRING}
 *       / {@code DIRECT_STRING}；</li>
 *   <li>表头来自 {@code @ExcelProperty} 注解（开发者写死的常量，不是外部输入），不参与中和，
 *       避免列名无端多出一个撇号。</li>
 * </ul>
 *
 * <p><b>真实风险有多大（实测，不要夸大）</b>：POI 6.0.0 + Fesod 2.1.0 写出的 {@code =1+1} 单元格是
 * {@code STRING} 类型而不是 {@code FORMULA} 类型，xlsx 本身不会被 Excel 求值。本处理器防的是
 * 「导出数据被再次转成 CSV/纯文本后二次分发」这类下游链路——那里正是 {@code CsvUtils} 文档里
 * 描述的注入场景。故它是<b>纵深防御</b>，不能替代「导出字段的访问控制」。</p>
 *
 * <p><b>代价（明确写在这里）</b>：被中和的文本单元显示时带一个前导撇号，读回也不再是原值，
 * 与 {@code CsvUtils} 的单向变换一致：安全优先于「原样往返」。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
final class FormulaInjectionCellWriteHandler implements CellWriteHandler {

    /** 会被表格软件当公式解析的危险首字符（与 {@code CsvUtils} 保持同一组）。 */
    private static final char[] FORMULA_PREFIXES = {'=', '+', '-', '@', '\t', '\r'};

    /** 中和前缀：表格软件把单引号视为「强制文本」。 */
    private static final char NEUTRALIZE_PREFIX = '\'';

    @Override
    public void afterCellDataConverted(CellWriteHandlerContext context) {
        if (Boolean.TRUE.equals(context.getHead())) {
            return;
        }
        WriteCellData<?> cellData = context.getFirstCellData();
        if (cellData == null || !isText(cellData.getType())) {
            return;
        }
        String value = cellData.getStringValue();
        if (value == null || value.isEmpty() || !isDangerousPrefix(value.charAt(0))) {
            return;
        }
        cellData.setStringValue(NEUTRALIZE_PREFIX + value);
    }

    private static boolean isText(CellDataTypeEnum type) {
        return type == CellDataTypeEnum.STRING || type == CellDataTypeEnum.DIRECT_STRING;
    }

    private static boolean isDangerousPrefix(char first) {
        for (char prefix : FORMULA_PREFIXES) {
            if (first == prefix) {
                return true;
            }
        }
        return false;
    }
}
