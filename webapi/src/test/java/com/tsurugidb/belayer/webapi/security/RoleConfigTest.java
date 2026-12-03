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
package com.tsurugidb.belayer.webapi.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tsurugidb.belayer.webapi.exception.IORuntimeException;
import com.tsurugidb.belayer.webapi.exception.InvalidSettingException;

public class RoleConfigTest {

    private static final String FILE_NAME = "belayer_role_users.json";

    private RoleConfig newConfig(Path dir) {
        var permissionConfig = mock(PermissionConfig.class);
        when(permissionConfig.isValidRole(anyString())).thenReturn(true);
        var config = new RoleConfig();
        ReflectionTestUtils.setField(config, "permissionConfig", permissionConfig);
        ReflectionTestUtils.setField(config, "mapper", new ObjectMapper());
        ReflectionTestUtils.setField(config, "dumpFileDir", dir.toString());
        ReflectionTestUtils.setField(config, "defaultUserRoleMappingJsonString", "{\"ROLE_ADMIN\":[\"tsurugi\"]}");
        return config;
    }

    @Test
    public void testDefaultMappingIsUsedAndSaved(@TempDir Path dir) throws Exception {
        var config = newConfig(dir);
        config.init();

        assertEquals(List.of("ROLE_ADMIN"), config.getRolesByUserId("tsurugi"));
        assertEquals(List.of(), config.getRolesByUserId("tsurugi2"));
        assertEquals("{\"ROLE_ADMIN\":[\"tsurugi\"]}", Files.readString(dir.resolve(FILE_NAME)));
    }

    @Test
    public void testUpdateIsSavedAndApplied(@TempDir Path dir) throws Exception {
        var config = newConfig(dir);
        config.init();

        config.applyConfByJson("{\"ROLE_ADMIN\":[\"tsurugi\"],\"ROLE_USER\":[\"user_.*\"]}");

        assertEquals(List.of("ROLE_USER"), config.getRolesByUserId("user_1"));
        assertTrue(Files.readString(dir.resolve(FILE_NAME)).contains("user_.*"));

        // a restart reads the saved mapping
        var restarted = newConfig(dir);
        restarted.init();
        assertEquals(List.of("ROLE_USER"), restarted.getRolesByUserId("user_1"));
    }

    @Test
    public void testInvalidRegularExpressionIsRejected(@TempDir Path dir) throws Exception {
        var config = newConfig(dir);
        config.init();
        String saved = Files.readString(dir.resolve(FILE_NAME));

        var ex = assertThrows(InvalidSettingException.class,
                () -> config.applyConfByJson("{\"ROLE_ADMIN\":[\".*\"],\"ROLE_USER\":[\"[\"]}"));

        assertTrue(ex.getMessage().contains("ROLE_USER"), ex.getMessage());
        assertTrue(ex.getMessage().contains("pattern:["), ex.getMessage());
        // nothing changed, in memory or in the file
        assertEquals(List.of("ROLE_ADMIN"), config.getRolesByUserId("tsurugi"));
        assertEquals(List.of(), config.getRolesByUserId("alice"));
        assertEquals(saved, Files.readString(dir.resolve(FILE_NAME)));
    }

    @Test
    public void testNullPatternIsRejected(@TempDir Path dir) throws Exception {
        var config = newConfig(dir);
        config.init();

        assertThrows(InvalidSettingException.class, () -> config.applyConfByJson("{\"ROLE_USER\":[null]}"));
        assertThrows(InvalidSettingException.class, () -> config.applyConfByJson("{\"ROLE_USER\":null}"));
        assertEquals(List.of("ROLE_ADMIN"), config.getRolesByUserId("tsurugi"));
    }

    @Test
    public void testFailedSaveKeepsCurrentMapping(@TempDir Path dir) throws Exception {
        var config = newConfig(dir);
        config.init();

        // make the file unwritable by replacing it with a directory
        Path file = dir.resolve(FILE_NAME);
        Files.delete(file);
        Files.createDirectory(file);

        assertThrows(IORuntimeException.class,
                () -> config.applyConfByJson("{\"ROLE_ADMIN\":[\".*\"]}"));
        assertEquals(List.of(), config.getRolesByUserId("alice"));
        assertEquals(List.of("ROLE_ADMIN"), config.getRolesByUserId("tsurugi"));
    }

    @Test
    public void testInvalidSavedMappingStopsStartup(@TempDir Path dir) throws Exception {
        // a file saved by an older version, which did not check the patterns
        Path file = dir.resolve(FILE_NAME);
        Files.writeString(file, "{\"ROLE_ADMIN\":[\".*\"],\"ROLE_USER\":[\"[\"]}");

        var config = newConfig(dir);
        var ex = assertThrows(InvalidSettingException.class, config::init);

        assertTrue(ex.getMessage().contains(file.toString()), ex.getMessage());
        assertTrue(ex.getMessage().contains("pattern:["), ex.getMessage());
        // the file is left as it is for the administrator to fix
        assertEquals("{\"ROLE_ADMIN\":[\".*\"],\"ROLE_USER\":[\"[\"]}", Files.readString(file));
    }

    @Test
    public void testUnwritableStorageDoesNotStopStartup(@TempDir Path dir) throws Exception {
        // the storage root is a regular file, so the mapping file cannot be created under it
        Path notADirectory = dir.resolve("storage");
        Files.writeString(notADirectory, "");

        var config = newConfig(notADirectory);
        config.init();

        assertEquals(List.of("ROLE_ADMIN"), config.getRolesByUserId("tsurugi"));
        assertFalse(Files.isDirectory(notADirectory));
    }
}
