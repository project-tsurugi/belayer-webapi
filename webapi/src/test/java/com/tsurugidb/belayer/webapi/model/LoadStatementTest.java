/*
 * Copyright 2026 tsurugi project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.tsurugidb.belayer.webapi.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.stream.Collectors;

import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.MessageTypeParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.tsurugidb.belayer.webapi.dto.ColumnMapping;
import com.tsurugidb.belayer.webapi.dto.LoadColumnMapping;
import com.tsurugidb.belayer.webapi.exception.BadRequestException;
import com.tsurugidb.sql.proto.SqlCommon.Column;
import com.tsurugidb.tsubakuro.sql.TableMetadata;

/**
 * The column numbers of a column mapping ("@N") count from 1, as the API specification says.
 */
public class LoadStatementTest {

    private static final MessageType SCHEMA = MessageTypeParser.parseMessageType(
            "message csv { optional binary x (STRING); optional binary y (STRING); optional binary z (STRING); }");

    private static LoadStatement statement(ColumnMapping... mappings) {
        TableMetadata table = mock(TableMetadata.class);
        doReturn(List.of(column("a"), column("b"), column("c"))).when(table).getColumns();
        return LoadStatement.builder()
                .tableName("m")
                .tableMetadata(table)
                .schema(SCHEMA)
                .mappings(List.of(mappings))
                .build();
    }

    private static Column column(String name) {
        return Column.newBuilder().setName(name).build();
    }

    private static ColumnMapping mapping(String target, String source) {
        var mapping = new ColumnMapping();
        mapping.setTargetColumn(target);
        mapping.setSourceColumn(source);
        return mapping;
    }

    private static List<String> pairs(List<LoadColumnMapping> mappings) {
        return mappings.stream()
                .map(m -> m.getTableColumn().getName() + "<-" + m.getParquetColumn())
                .collect(Collectors.toList());
    }

    @Test
    void the_first_column_is_number_one() {
        var result = statement(mapping("@1", "@1"), mapping("@2", "@2"), mapping("@3", "@3")).getColMapping();

        assertEquals(List.of("a<-x", "b<-y", "c<-z"), pairs(result));
    }

    @Test
    void numbers_and_names_can_be_mixed() {
        var result = statement(mapping("a", "@1"), mapping("@3", "y")).getColMapping();

        assertEquals(List.of("a<-x", "c<-y"), pairs(result));
    }

    @ParameterizedTest
    @ValueSource(strings = { "@0", "@-1", "@4" })
    void a_table_column_number_out_of_range_is_an_error(String number) {
        var target = statement(mapping(number, "x"));

        var ex = assertThrows(BadRequestException.class, target::getColMapping);
        assertTrue(ex.getMessage().contains(
                "Invalid column mapping definition. Column Index is out of bounds. definition:" + number),
                ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = { "@0", "@-1", "@4" })
    void a_file_column_number_out_of_range_is_an_error(String number) {
        var target = statement(mapping("a", number));

        var ex = assertThrows(BadRequestException.class, target::getColMapping);
        assertTrue(ex.getMessage().contains(
                "Invalid column mapping definition. Column Index is out of bounds. definition:" + number),
                ex.getMessage());
    }
}
