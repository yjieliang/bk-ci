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

package com.tencent.devops.common.pipeline.utils

import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PublicVarOverrideUtilsTest {

    private fun prop(
        id: String,
        type: BuildFormPropertyType = BuildFormPropertyType.STRING,
        required: Boolean = true,
        constant: Boolean? = false,
        defaultValue: Any = "default"
    ) = BuildFormProperty(
        id = id,
        required = required,
        constant = constant,
        type = type,
        defaultValue = defaultValue,
        options = null,
        desc = null,
        repoHashId = null,
        relativePath = null,
        scmType = null,
        containerType = null,
        glob = null,
        properties = null
    )

    @Test
    fun overrideRulesAndTypeValidationTest() {
        assertTrue(PublicVarOverrideUtils.isInputVariable(prop("a")))
        assertFalse(PublicVarOverrideUtils.isInputVariable(prop("a", required = false)))
        assertFalse(PublicVarOverrideUtils.isInputVariable(prop("a", constant = true)))

        val target = prop("a", defaultValue = "origin")
        PublicVarOverrideUtils.applyOverride(target, mapOf("a" to "changed"))
        assertEquals("changed", target.defaultValue)
        PublicVarOverrideUtils.applyOverride(target, mapOf("a" to null))
        assertEquals("changed", target.defaultValue)

        val invalidBool = prop("flag", type = BuildFormPropertyType.BOOLEAN, defaultValue = "origin")
        PublicVarOverrideUtils.applyOverride(invalidBool, mapOf("flag" to "not-bool"))
        assertEquals("origin", invalidBool.defaultValue)
        assertFalse(PublicVarOverrideUtils.isValidOverrideValue(invalidBool, "abc"))

        val multiple = prop("multi", type = BuildFormPropertyType.MULTIPLE)
        PublicVarOverrideUtils.applyOverride(multiple, mapOf("multi" to listOf("a", "b")))
        assertEquals("a,b", multiple.defaultValue)
    }

    @Test
    fun mergeOldValuesOnlyForGroupsWithoutExplicitYamlValuesTest() {
        val newModel = Model(name = "new", desc = null, stages = emptyList()).apply {
            publicVarGroups = listOf(
                PublicVarGroupRef.create(groupName = "group_old"),
                PublicVarGroupRef.create(groupName = "group_yaml", overrideValues = mapOf("B" to "yaml"))
            )
        }
        val oldPublicVarGroups = listOf(
            PublicVarGroupRef.create(groupName = "group_old", overrideValues = mapOf("A" to "old")),
            PublicVarGroupRef.create(groupName = "group_yaml", overrideValues = mapOf("B" to "old"))
        )

        val merged = PublicVarOverrideUtils.mergeOldValues(
            newModel = newModel,
            oldPublicVarGroups = oldPublicVarGroups,
            explicitValueGroupNames = setOf("group_yaml")
        )

        assertEquals(setOf("group_old"), merged)
        assertEquals(mapOf("A" to "old"), newModel.publicVarGroups!![0].overrideValues)
        assertEquals(mapOf("B" to "yaml"), newModel.publicVarGroups!![1].overrideValues)
    }

    @Test
    fun mergeOldValuesSkipsGroupExplicitlyClearedInPreviousYamlTest() {
        val newModel = Model(name = "new", desc = null, stages = emptyList()).apply {
            publicVarGroups = listOf(
                PublicVarGroupRef.create(groupName = "group_cleared"),
                PublicVarGroupRef.create(groupName = "group_old_file")
            )
        }
        val oldPublicVarGroups = listOf(
            PublicVarGroupRef.create(groupName = "group_cleared", overrideValues = mapOf("A" to "old")),
            PublicVarGroupRef.create(groupName = "group_old_file", overrideValues = mapOf("B" to "old"))
        )

        val merged = PublicVarOverrideUtils.mergeOldValues(
            newModel = newModel,
            oldPublicVarGroups = oldPublicVarGroups,
            explicitValueGroupNames = emptySet(),
            previousExplicitValueGroupNames = setOf("group_cleared")
        )

        assertEquals(setOf("group_old_file"), merged)
        assertEquals(null, newModel.publicVarGroups!![0].overrideValues)
        assertEquals(mapOf("B" to "old"), newModel.publicVarGroups!![1].overrideValues)
    }

    @Test
    fun extractPublicVarGroupsFromModelJsonTest() {
        val modelJson = """
            {
              "name": "pipeline",
              "stages": [{"containers": []}],
              "publicVarGroups": [
                {"groupName": "group_a", "overrideValues": {"A": "custom"}}
              ]
            }
        """.trimIndent()
        val groups = PublicVarOverrideUtils.extractPublicVarGroupsFromModelJson(modelJson)
        assertEquals(1, groups?.size)
        assertEquals("group_a", groups?.get(0)?.groupName)
        assertEquals(mapOf("A" to "custom"), groups?.get(0)?.overrideValues)
        assertNull(PublicVarOverrideUtils.extractPublicVarGroupsFromModelJson(""))
        assertNull(PublicVarOverrideUtils.extractPublicVarGroupsFromModelJson("{invalid"))
        assertNull(PublicVarOverrideUtils.extractPublicVarGroupsFromModelJson("""{"name":"p"}"""))
    }
}
