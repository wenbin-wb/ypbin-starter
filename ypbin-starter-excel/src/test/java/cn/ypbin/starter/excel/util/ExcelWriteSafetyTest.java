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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Excel 导出侧安全与健壮性用例：sheet 名清洗（非法字符 / 超长 / 重名）与公式注入中和。
 *
 * <p>断言都落在**写出的 xlsx 文件本身**（用 POI 读回），而不是「调用了某个方法」：sheet 名的截断与
 * 重名合并都是 POI/Fesod 的运行时行为，只读代码无法确认，实测数据见
 * {@link SheetNameAllocator} 与 {@link FormulaInjectionCellWriteHandler} 的类注释。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class ExcelWriteSafetyTest {

    private static final String HEADER = "用户名";

    public static class ExportRow {
        @ExcelProperty(HEADER)
        private String username;

        @ExcelProperty("年龄")
        private Integer age;

        public ExportRow() {
        }

        public ExportRow(String username, Integer age) {
            this.username = username;
            this.age = age;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public Integer getAge() {
            return age;
        }

        public void setAge(Integer age) {
            this.age = age;
        }
    }

    public static class TimedRow {
        @ExcelProperty("时间")
        private LocalDateTime time;

        public TimedRow() {
        }

        public TimedRow(LocalDateTime time) {
            this.time = time;
        }

        public LocalDateTime getTime() {
            return time;
        }

        public void setTime(LocalDateTime time) {
            this.time = time;
        }
    }

    @Test
    @DisplayName("sheet 名：超过 31 字符按 POI 上限截断，且不抛异常")
    void longSheetNameShouldBeTruncated() throws Exception {
        String longName = "超长标题" + "很长".repeat(40);

        String actualName = writeAndReadSheetName(longName, List.of(new ExportRow("a", 1)));

        assertThat(actualName).hasSize(SheetNameAllocator.MAX_SHEET_NAME_LENGTH);
        assertThat(actualName).isEqualTo(longName.substring(0, SheetNameAllocator.MAX_SHEET_NAME_LENGTH));
    }

    @Test
    @DisplayName("sheet 名：非法字符与首尾单引号被替换/剥离，不抛 IllegalArgumentException")
    void illegalSheetNameCharactersShouldBeReplaced() {
        // POI 对 []:*?/\ 与控制字符直接抛 IllegalArgumentException（实测）
        String rawName = "'设备/台账:2026*01?[草稿]'";

        // 早前这里会抛 IllegalArgumentException("Invalid char (/) found ...")，叠到全局异常处理器即 500
        String actualName = writeAndReadSheetName(rawName, List.of(new ExportRow("a", 1)));

        assertThat(actualName).isEqualTo("设备_台账_2026_01__草稿_");
        assertThat(actualName).doesNotContain("/").doesNotContain("[");
    }

    @Test
    @DisplayName("sheet 名：空名/纯空白回退默认名，不会产出非法空 sheet 名")
    void blankSheetNameShouldFallBackToDefault() {
        assertThat(writeAndReadSheetName("", List.of())).isEqualTo(SheetNameAllocator.DEFAULT_SHEET_NAME);
        assertThat(writeAndReadSheetName("   ", List.of())).isEqualTo(SheetNameAllocator.DEFAULT_SHEET_NAME);
        // 清洗器的空值兜底（@Nullable 入参；ExcelUtils 的公开签名仍要求非空）
        assertThat(SheetNameAllocator.sanitize(null)).isEqualTo(SheetNameAllocator.DEFAULT_SHEET_NAME);
    }

    @Test
    @DisplayName("多 sheet：重名不会被合并，各自独立成表并保留数据")
    void duplicateSheetNamesShouldStaySeparate() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtils.writeMultiSheet(out, List.of(
            ExcelUtils.SheetData.of("汇总", ExportRow.class, List.of(new ExportRow("a", 1))),
            ExcelUtils.SheetData.of("汇总", ExportRow.class, List.of(new ExportRow("b", 2)))));

        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(2);
            assertThat(workbook.getSheetName(0)).isEqualTo("汇总");
            assertThat(workbook.getSheetName(1)).isEqualTo("汇总(2)");
            // 数据各在各的表里：表头 1 行 + 数据 1 行
            assertThat(workbook.getSheetAt(0).getLastRowNum()).isEqualTo(1);
            assertThat(workbook.getSheetAt(1).getLastRowNum()).isEqualTo(1);
            assertThat(workbook.getSheetAt(1).getRow(1).getCell(0).toString()).isEqualTo("b");
        }
    }

    @Test
    @DisplayName("多 sheet：截断后撞名的长标题也各自独立（追加序号不超过 31 字符）")
    void truncatedNameCollisionShouldBeDisambiguated() throws Exception {
        String prefix = "同名长标题".repeat(10);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtils.writeMultiSheet(out, List.of(
            ExcelUtils.SheetData.of(prefix + "甲", ExportRow.class, List.of(new ExportRow("a", 1))),
            ExcelUtils.SheetData.of(prefix + "乙", ExportRow.class, List.of(new ExportRow("b", 2)))));

        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(2);
            assertThat(workbook.getSheetName(0)).hasSize(SheetNameAllocator.MAX_SHEET_NAME_LENGTH);
            assertThat(workbook.getSheetName(1)).hasSize(SheetNameAllocator.MAX_SHEET_NAME_LENGTH);
            assertThat(workbook.getSheetName(1)).endsWith("(2)").isNotEqualTo(workbook.getSheetName(0));
        }
    }

    @Test
    @DisplayName("公式注入：危险首字符的文本单元格前置单引号，数值不被误伤")
    void dangerousTextCellsShouldBeNeutralized() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtils.write(out, "注入", ExportRow.class, List.of(
            new ExportRow("=1+1", 20),
            new ExportRow("+1", -1),
            new ExportRow("-1", 30),
            new ExportRow("@SUM(A1:A2)", 40),
            new ExportRow("\tcmd", 50),
            new ExportRow("\rcmd", 60),
            new ExportRow("alice", 70),
            new ExportRow("'=已转义", 80)));

        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertText(sheet, 1, "'=1+1");
            assertText(sheet, 2, "'+1");
            assertText(sheet, 3, "'-1");
            assertText(sheet, 4, "'@SUM(A1:A2)");
            assertText(sheet, 5, "'\tcmd");
            assertText(sheet, 6, "'\rcmd");
            assertText(sheet, 7, "alice");
            // 已经是「强制文本」的撇号前缀不重复叠加
            assertText(sheet, 8, "'=已转义");

            // 数值列全部保持数值类型与原值：负数列若被当作文本中和，就说明误伤了数值
            assertThat(cellAt(sheet, 1, 1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(cellAt(sheet, 2, 1).getNumericCellValue()).isEqualTo(-1.0);
            assertThat(cellAt(sheet, 3, 1).getNumericCellValue()).isEqualTo(30.0);
        }
    }

    @Test
    @DisplayName("公式注入：日期单元格不被误伤（DATE 类型不参与中和）")
    void dateCellsShouldNotBeNeutralized() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtils.write(out, "时间", TimedRow.class, List.of(new TimedRow(LocalDateTime.of(2026, 12, 10, 8, 30))));

        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()))) {
            Cell cell = cellAt(workbook.getSheetAt(0), 1, 0);
            assertThat(cell.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(cell.getNumericCellValue()).isPositive();
        }
    }

    /** 写出后读回第一个 sheet 的名称（Workbook 关闭后不能再取对象，故只回传名称）。 */
    private String writeAndReadSheetName(String sheetName, List<ExportRow> data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtils.write(out, sheetName, ExportRow.class, data);
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()))) {
            return workbook.getSheetAt(0).getSheetName();
        } catch (IOException e) {
            throw new IllegalStateException("读回导出的 xlsx 失败", e);
        }
    }


    private void assertText(Sheet sheet, int rowIndex, String expected) {
        Cell cell = cellAt(sheet, rowIndex, 0);
        assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
        assertThat(cell.getStringCellValue()).isEqualTo(expected);
    }

    private Cell cellAt(Sheet sheet, int rowIndex, int columnIndex) {
        var row = sheet.getRow(rowIndex);
        assertThat(row).as("第 %s 行必须存在", rowIndex).isNotNull();
        return row.getCell(columnIndex);
    }
}
