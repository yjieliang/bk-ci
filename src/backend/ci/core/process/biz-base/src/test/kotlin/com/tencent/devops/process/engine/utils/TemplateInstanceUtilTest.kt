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

package com.tencent.devops.process.engine.utils

import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.container.Stage
import com.tencent.devops.common.pipeline.container.TriggerContainer
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.TemplateVariable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TemplateInstanceUtilTest {

    private fun param(
        id: String,
        varGroupName: String? = null,
        type: BuildFormPropertyType = BuildFormPropertyType.STRING,
        required: Boolean = true,
        constant: Boolean? = false
    ) = BuildFormProperty(
        id = id,
        required = required,
        constant = constant,
        type = type,
        defaultValue = "default",
        options = null,
        desc = null,
        repoHashId = null,
        relativePath = null,
        scmType = null,
        containerType = null,
        glob = null,
        properties = null,
        varGroupName = varGroupName
    )

    private fun modelWith(params: List<BuildFormProperty>): Model {
        return Model(
            name = "test",
            desc = null,
            stages = listOf(
                Stage(
                    id = "stage-1",
                    containers = listOf(TriggerContainer(params = params.toMutableList()))
                )
            )
        )
    }

    @Test
    fun templateOwnParamBehaviorsKeptTest() {
        val overrideVariables = listOf(TemplateVariable(key = "A", value = "custom"))
        assertEquals(
            overrideVariables,
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(listOf(param("A"))),
                templateModel = modelWith(listOf(param("A"))),
                templateVariables = overrideVariables
            )
        )
        val followVariables = listOf(TemplateVariable(key = "A", value = null, allowModifyAtStartup = false))
        assertEquals(
            followVariables,
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(listOf(param("A"))),
                templateModel = modelWith(listOf(param("A"))),
                templateVariables = followVariables
            )
        )
    }

    @Test
    fun removedGroupVariableOverrideDroppedTest() {
        val variables = listOf(TemplateVariable(key = "A", value = "custom"))
        assertNull(
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(listOf(param("A", varGroupName = "group_a"))),
                templateModel = modelWith(listOf(param("A"))),
                templateVariables = variables
            )
        )
        // 旧参数未展开（如动态组成员被移除）且模板移除变量组后也应丢弃
        assertNull(
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(emptyList()),
                templateModel = modelWith(listOf(param("A"))),
                templateVariables = variables
            )
        )
    }

    @Test
    fun typeChangedOrMovedToGroupOverrideDroppedTest() {
        val variables = listOf(TemplateVariable(key = "A", value = "custom"))
        assertNull(
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(listOf(param("A", varGroupName = "group_a"))),
                templateModel = modelWith(
                    listOf(param("A", varGroupName = "group_a", type = BuildFormPropertyType.BOOLEAN))
                ),
                templateVariables = variables
            )
        )
        assertNull(
            TemplateInstanceUtil.mergeUpgradeTemplateVariables(
                instanceModel = modelWith(listOf(param("A"))),
                templateModel = modelWith(
                    listOf(param("A", varGroupName = "group_a", type = BuildFormPropertyType.BOOLEAN))
                ),
                templateVariables = variables
            )
        )
    }
}
