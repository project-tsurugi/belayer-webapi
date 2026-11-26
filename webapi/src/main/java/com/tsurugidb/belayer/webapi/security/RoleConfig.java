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
package com.tsurugidb.belayer.webapi.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import javax.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tsurugidb.belayer.webapi.exception.IORuntimeException;
import com.tsurugidb.belayer.webapi.exception.InvalidSettingException;

import lombok.extern.slf4j.Slf4j;

/**
 * This holds role-user mappings.
 */
@Configuration
@Slf4j
public class RoleConfig {
    private static final String DUMP_FILE_NAME = "belayer_role_users.json";

    @Value("${webapi.user_role.data.directory}")
    private String dumpFileDir;

    @Value("${webapi.user_role.default.mapping}")
    private String defaultUserRoleMappingJsonString;

    @Autowired
    private PermissionConfig permissionConfig;

    @Autowired
    private ObjectMapper mapper;

    private String jsonFilePath;

    /**
     * Role to User Id Matcher Map
     * 
     * key: role name
     * value: Set of User ID matchers
     */
    Map<String, Set<String>> roleUserMap;

    /**
     * The User ID matchers of roleUserMap, compiled.
     *
     * key: role name
     * value: compiled User ID matchers
     */
    private Map<String, List<Pattern>> roleUserPatterns;

    /**
     * init role-user mapping
     *
     * The saved mapping is used if it exists, otherwise the default mapping is used and saved.
     *
     * @throws InvalidSettingException the saved mapping (or the default mapping) is invalid.
     */
    @PostConstruct
    synchronized public void init() throws InvalidSettingException {
        jsonFilePath = dumpFileDir + "/" + DUMP_FILE_NAME;

        String jsonString = readFromJsonFile();
        if (jsonString != null) {
            // Do not fall back to the default mapping: it may give every user the admin role.
            try {
                apply(parseConf(jsonString), false);
            } catch (InvalidSettingException ex) {
                throw new InvalidSettingException(
                        "Invalid role-user mapping in " + jsonFilePath + ". Fix the file and restart. " + ex.getMessage(),
                        ex);
            }
            return;
        }

        apply(parseConf(defaultUserRoleMappingJsonString), false);
        try {
            dumpToJsonFile();
        } catch (IORuntimeException ex) {
            log.warn("Failed to save the default role-user mapping to {}. An update of the mapping fails until it can be saved.",
                    jsonFilePath, ex);
        }
    }

    /**
     * Return User's roles
     *
     * @param userId User ID
     * @return Set of role names
     */
    public synchronized List<String> getRolesByUserId(String userId) {
        List<String> roles = new ArrayList<>();
        for (var entry : roleUserPatterns.entrySet()) {
            var role = entry.getKey();
            for (Pattern userCondition : entry.getValue()) {
                // regexp match of the whole User ID
                if (userCondition.matcher(userId).matches()) {
                    roles.add(role);
                }
            }
        }
        return roles;
    }

    /**
     * Return role-permission mappings.
     * 
     * @return defined role-permission mappings
     */
    public synchronized Map<String, Set<String>> getRoleDefinition() {

        return permissionConfig.getRoleDefinition();
    }

    /**
     * return user-role mapping as JSON string.
     * 
     * @return user-role mapping JSON string.
     */
    public synchronized String dumpToJson() {
        return toJson(roleUserMap);
    }

    private String toJson(Map<String, Set<String>> map) {
        try {
            return mapper.writeValueAsString(map);
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }

    /**
     * update user-role mapping from JSON string.
     *
     * The new mapping is checked and saved to the file first, and takes effect only if both succeed.
     * Otherwise the current mapping stays as it is.
     *
     * @param jsonString user-role mapping from JSON
     * @throws InvalidSettingException the JSON is invalid, contains no roles, contains an unknown role name,
     *                                 or contains a User ID matcher that is not a valid regular expression.
     * @throws IORuntimeException      failed to save the new mapping to the file.
     */
    public synchronized void applyConfByJson(String jsonString) throws InvalidSettingException {

        log.debug(jsonString);
        apply(parseConf(jsonString), true);
    }

    private static final class RoleUserConf {
        private final Map<String, Set<String>> roleUserMap;
        private final Map<String, List<Pattern>> roleUserPatterns;

        RoleUserConf(Map<String, Set<String>> roleUserMap, Map<String, List<Pattern>> roleUserPatterns) {
            this.roleUserMap = roleUserMap;
            this.roleUserPatterns = roleUserPatterns;
        }
    }

    private RoleUserConf parseConf(String jsonString) throws InvalidSettingException {
        Map<String, Set<String>> newRoleUserMap;
        try {
            newRoleUserMap = mapper.readValue(jsonString,
                    new TypeReference<LinkedHashMap<String, Set<String>>>() {
                    });
        } catch (JacksonException ex) {
            throw new InvalidSettingException("Invalid json expression.", ex);
        }
        if (newRoleUserMap == null) {
            throw new InvalidSettingException("Invalid Setting. mapping:" + jsonString);
        }
        if (newRoleUserMap.size() == 0) {
            throw new InvalidSettingException("No roles assinged. mapping:" + jsonString);
        }

        Map<String, List<Pattern>> newPatterns = new LinkedHashMap<>();
        for (var entry : newRoleUserMap.entrySet()) {
            var roleName = entry.getKey();

            if (!permissionConfig.isValidRole(roleName)) {
                throw new InvalidSettingException("Invalid Role name. role name:" + roleName);
            }
            if (entry.getValue() == null) {
                throw new InvalidSettingException("No user list for the role. role name:" + roleName);
            }

            List<Pattern> patterns = new ArrayList<>();
            for (String userCondition : entry.getValue()) {
                if (userCondition == null) {
                    throw new InvalidSettingException("Null user ID pattern. role name:" + roleName);
                }
                try {
                    patterns.add(Pattern.compile(userCondition));
                } catch (PatternSyntaxException ex) {
                    throw new InvalidSettingException("Invalid user ID pattern (regular expression). role name:"
                            + roleName + ", pattern:" + userCondition + ", cause:" + ex.getDescription(), ex);
                }
            }
            newPatterns.put(roleName, patterns);
        }
        return new RoleUserConf(newRoleUserMap, newPatterns);
    }

    private void apply(RoleUserConf conf, boolean save) {
        if (save) {
            // save first: on failure the current mapping stays in effect, in memory and in the file.
            writeJsonFile(toJson(conf.roleUserMap));
        }
        roleUserMap = conf.roleUserMap;
        roleUserPatterns = conf.roleUserPatterns;
    }

    private synchronized String readFromJsonFile() {

        if (Files.exists(Path.of(jsonFilePath)) && !Files.isDirectory(Path.of(jsonFilePath))) {
            try {
                String jsonString = Files.readString(Path.of(jsonFilePath));
                return jsonString;
            } catch (IOException ex) {
                try {
                    Files.delete(Path.of(jsonFilePath));
                } catch (IOException ignore) {
                    // ignore
                }
                return null;
            }
        }

        return null;
    }

    private synchronized void dumpToJsonFile() {
        writeJsonFile(dumpToJson());
    }

    private void writeJsonFile(String jsonString) {
        try {
            var parent = Path.of(jsonFilePath).getParent();
            if (!Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            Files.writeString(Path.of(jsonFilePath), jsonString);
        } catch (IOException ex) {
            throw new IORuntimeException("Failed to save the role-user mapping to " + jsonFilePath + ".", ex);
        }
    }

}
