/*
 * Copyright 2023 tsurugi project.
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
package com.tsurugidb.belayer.webapi.service;


import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ParquetServiceTest {

    ParquetService target = new ParquetService();

    private static final String TEST_PARQUET_TYPES = "./src/test/files/parquet/types.parquet";
    private static final String TEST_PARQUET_DECIMAL = "./src/test/files/parquet/decimals.parquet";
    private static final String TEST_CSV = "./src/test/files/parquet/type.csv";
    private static final String OUT_DIR = "./src/test/files/parquet/out/";

    // @Test
    public void test_getSchemaFromParquet() {

        var schema = target.getSchemaFromParquet(TEST_PARQUET_TYPES);
        System.out.println("schema:" + schema.toString());

    }

    @Test
    public void test_convertParquetToCsv() {

        target.convertParquetToCsv(TEST_PARQUET_TYPES, OUT_DIR + "/type.csv");

    }

    @Test
    public void test_convertParquetToCsv2() {

        target.convertParquetToCsv(TEST_PARQUET_DECIMAL, OUT_DIR + "/decimal.csv");

    }

    @Test
    public void test_convertCsvToParquet() {

        target.convertCsvToParquet(TEST_CSV, OUT_DIR + "/type.parquet");

    }

    @Test
    public void test_toTimeString() throws Exception {

        long millisec = new SimpleDateFormat("HH:mm:ss.SSSX").parse("01:02:03.123Z").getTime();

        var nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(456789)).longValue();

        String timeString = target.toTimeString(nanos, true, ZoneId.of("+0900"));

        assertEquals("01:02:03.123456789", timeString);
    }

    @Test
    public void test_toTimeString2() throws Exception {

        long millisec = new SimpleDateFormat("HH:mm:ss.SSSX").parse("01:02:03.123Z").getTime();

        var nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(456789)).longValue();

        String timeString = target.toTimeString(nanos, true, ZoneId.of("UTC"));

        assertEquals("01:02:03.123456789", timeString);
    }

    @Test
    public void test_toTimeString3() throws Exception {

        long millisec = new SimpleDateFormat("HH:mm:ss.SSSX").parse("01:02:03.123Z").getTime();

        var nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(456789)).longValue();

        String timeString = target.toTimeString(nanos, false, ZoneId.of("+0900"));

        assertEquals("01:02:03.123456789", timeString);
    }

    @Test
    public void test_toDateTimeString() throws Exception {

        long millisec = new SimpleDateFormat("yyyy/MM/dd HH:mm:ssX").parse("2025/06/01 01:02:03Z").getTime();

        BigInteger nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(123456789));

        String timeString = target.toDateTimeString(nanos, true, ZoneId.of("+0900"));

        assertEquals("2025-06-01 01:02:03.123456789", timeString);
    }

    @Test
    public void test_toDateTimeString2() throws Exception {

        long millisec = new SimpleDateFormat("yyyy/MM/dd HH:mm:ssX").parse("2025/06/01 01:02:03Z").getTime();

        BigInteger nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(123456789));

        String timeString = target.toDateTimeString(nanos, true, ZoneId.of("UTC"));

        assertEquals("2025-06-01 01:02:03.123456789", timeString);
    }

    @Test
    public void test_toDateTimeString3() throws Exception {

        long millisec = new SimpleDateFormat("yyyy/MM/dd HH:mm:ssX").parse("2025/06/01 01:02:03Z").getTime();

        BigInteger nanos = BigInteger.valueOf(millisec)
                .multiply(BigInteger.valueOf(1000000L))
                .add(BigInteger.valueOf(123456789));

        String timeString = target.toDateTimeString(nanos, false, ZoneId.of("+0900"));

        assertEquals("2025-06-01 01:02:03.123456789", timeString);
    }

    @Test
    public void test_toDateTimeString_beforeEpochWithFraction() throws Exception {

        // 1969-12-31 23:59:59.5 (UTC)
        BigInteger nanos = BigInteger.valueOf(-500000000L);

        assertEquals("1969-12-31 23:59:59.500000000", target.toDateTimeString(nanos, false, ZoneId.of("+0900")));
        assertEquals("1969-12-31 23:59:59.500000000", target.toDateTimeString(nanos, true, ZoneId.of("+0900")));
    }

    @Test
    public void test_toDateTimeString_beforeEpochOneNanosecond() throws Exception {

        BigInteger nanos = BigInteger.valueOf(-1L);

        assertEquals("1969-12-31 23:59:59.999999999", target.toDateTimeString(nanos, false, ZoneId.of("+0900")));
        assertEquals("1969-12-31 23:59:59.999999999", target.toDateTimeString(nanos, true, ZoneId.of("+0900")));
    }

    @Test
    public void test_toDateTimeString_beforeEpochWholeSecond() throws Exception {

        // 1900-01-01 00:00:00 (UTC), no fraction of a second
        BigInteger nanos = BigInteger.valueOf(-2208988800L).multiply(BigInteger.valueOf(1000000000L));

        assertEquals("1900-01-01 00:00:00.000000000", target.toDateTimeString(nanos, false, ZoneId.of("+0900")));
    }

    @Test
    public void test_convertParquetToCsv_writesUtf8(@TempDir Path dir) throws Exception {

        // Japanese text, written as escapes so that the test does not depend on the source encoding.
        String text = "\u65e5\u672c\u8a9e\u30c6\u30ad\u30b9\u30c8";
        Path inCsv = dir.resolve("in.csv");
        Files.writeString(inCsv, "\"k\",\"v\"\n\"1\",\"" + text + "\"\n", StandardCharsets.UTF_8);
        Path parquet = dir.resolve("data.parquet");
        Path outCsv = dir.resolve("out.csv");

        target.convertCsvToParquet(inCsv.toString(), parquet.toString());
        target.convertParquetToCsv(parquet.toString(), outCsv.toString());

        // The output must be UTF-8 whatever the default charset of the JVM is.
        String out = new String(Files.readAllBytes(outCsv), StandardCharsets.UTF_8);
        assertEquals("\"k\",\"v\"\n\"1\",\"" + text + "\"\n", out);
    }

    @Test
    public void test_convertCsvToParquet_skipsBom(@TempDir Path dir) throws Exception {

        // Excel saves "CSV UTF-8" with a byte order mark.
        Path inCsv = dir.resolve("in.csv");
        Files.writeString(inCsv, "\ufeff\"k\",\"v\"\n\"1\",\"a\"\n", StandardCharsets.UTF_8);
        Path parquet = dir.resolve("data.parquet");
        Path outCsv = dir.resolve("out.csv");

        target.convertCsvToParquet(inCsv.toString(), parquet.toString());
        target.convertParquetToCsv(parquet.toString(), outCsv.toString());

        // The mark must not become a part of the first column name.
        String out = new String(Files.readAllBytes(outCsv), StandardCharsets.UTF_8);
        assertEquals("\"k\",\"v\"\n\"1\",\"a\"\n", out);
    }

    @Test
    public void test_convertCsvToParquet_keepsLeadingBomInValue(@TempDir Path dir) throws Exception {

        // Only the mark at the head of the file is skipped; one inside a value is data.
        Path inCsv = dir.resolve("in.csv");
        Files.writeString(inCsv, "\"k\",\"v\"\n\"1\",\"\ufeffa\"\n", StandardCharsets.UTF_8);
        Path parquet = dir.resolve("data.parquet");
        Path outCsv = dir.resolve("out.csv");

        target.convertCsvToParquet(inCsv.toString(), parquet.toString());
        target.convertParquetToCsv(parquet.toString(), outCsv.toString());

        String out = new String(Files.readAllBytes(outCsv), StandardCharsets.UTF_8);
        assertEquals("\"k\",\"v\"\n\"1\",\"\ufeffa\"\n", out);
    }

}
