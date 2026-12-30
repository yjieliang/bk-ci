/*
 * Tencent is pleased to support the open source community by making BK-CI 蓝鲸持续集成平台 available.
 *
 * Copyright (C) 2019 Tencent.  All rights reserved.
 *
 * BK-CI 蓝鲸持续集成平台 is licensed under the MIT license.
 *
 * A copy of the MIT License is included in this file.
 *
 *
 * Terms of the MIT License:
 * ---------------------------------------------------
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
 * rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
 * LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN
 * NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.tencent.devops.process.yaml.v3.models

import com.fasterxml.jackson.core.type.TypeReference
import com.tencent.devops.process.yaml.transfer.TransferMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VariableTemplateValuesTest {

    private fun parseRawTemplate(yaml: String): Any? {
        val root = TransferMapper.getObjectMapper().readValue(
            yaml, object : TypeReference<Map<String, Any?>>() {}
        )
        val variables = root["variables"] as Map<*, *>
        return variables["template"]
    }

    @Test
    fun valuesParsedAndExplicitGroupsDetectedTest() {
        val yaml = """
            version: v3.0
            variables:
              template:
                - name: common_build
                  version: v2
                  overrideValues:
                    COMMON_IMAGE: bkci/ci:machine-b
                    FLAG: true
                    COUNT: 3
                    MULTI:
                      - a
                      - b
        """.trimIndent()
        val templates = VariableTemplate.parseList(parseRawTemplate(yaml))
        assertEquals(1, templates.size)
        assertEquals("v2", templates[0].version)
        assertEquals(
            linkedMapOf(
                "COMMON_IMAGE" to "bkci/ci:machine-b",
                "FLAG" to true,
                "COUNT" to 3,
                "MULTI" to listOf("a", "b")
            ),
            templates[0].overrideValues
        )
        assertEquals(
            setOf("common_build"),
            VariableTemplate.parseExplicitValueGroupNames(parseRawTemplate(yaml))
        )
    }

    @Test
    fun missingOrEmptyValuesNormalizeToNullTest() {
        val yaml = """
            version: v3.0
            variables:
              template:
                - name: group_a
                - name: group_b
                  overrideValues: {}
        """.trimIndent()
        val templates = VariableTemplate.parseList(parseRawTemplate(yaml))
        assertEquals(2, templates.size)
        assertNull(templates[0].overrideValues)
        assertNull(templates[1].overrideValues)
        assertEquals(
            setOf("group_b"),
            VariableTemplate.parseExplicitValueGroupNames(parseRawTemplate(yaml))
        )
    }

    @Test
    fun valuesSerializationOmitsNullAndKeepsNonNullTest() {
        val mapper = TransferMapper.getObjectMapper()
        val withoutValues = mapper.readValue(
            mapper.writeValueAsString(VariableTemplate("group_a", "v1")),
            object : TypeReference<Map<String, Any?>>() {}
        )
        assertTrue(!withoutValues.containsKey("overrideValues"))
        val withValues = mapper.readValue(
            mapper.writeValueAsString(VariableTemplate("group_a", "v1", mapOf("VAR" to "value"))),
            object : TypeReference<Map<String, Any?>>() {}
        )
        assertEquals(mapOf("VAR" to "value"), withValues["overrideValues"])
    }
}
