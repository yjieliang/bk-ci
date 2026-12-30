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

package com.tencent.devops.process.yaml.transfer

import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.TemplateInstanceDescriptor
import com.tencent.devops.common.pipeline.container.Stage
import com.tencent.devops.common.pipeline.container.TriggerContainer
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.enums.TemplateRefType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.common.pipeline.pojo.TemplateVariable
import com.tencent.devops.process.yaml.v3.models.ExtendsTemplate
import com.tencent.devops.process.yaml.v3.models.VariableTemplate
import io.mockk.mockk
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class ModelTransferSyntaxTest {

    private val modelTransfer = ModelTransfer(
        client = mockk(relaxed = true),
        modelStage = mockk(relaxed = true),
        elementTransfer = mockk(relaxed = true),
        variableTransfer = mockk(relaxed = true),
        transferCache = mockk(relaxed = true)
    )

    private fun param(
        id: String,
        varGroupName: String? = null
    ) = BuildFormProperty(
        id = id,
        required = true,
        constant = false,
        type = BuildFormPropertyType.STRING,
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

    private fun model(
        params: List<BuildFormProperty>,
        publicVarGroups: List<PublicVarGroupRef>? = null,
        template: TemplateInstanceDescriptor? = null
    ): Model {
        return Model(
            name = "pipeline",
            desc = null,
            stages = listOf(
                Stage(
                    id = "stage-1",
                    containers = listOf(TriggerContainer(params = params.toMutableList()))
                )
            ),
            projectId = "project",
            pipelineId = "p-1",
            template = template,
            publicVarGroups = publicVarGroups
        )
    }

    private fun descriptor(variables: List<TemplateVariable>?): TemplateInstanceDescriptor {
        return TemplateInstanceDescriptor(
            templateRefType = TemplateRefType.ID,
            templateId = "t-1",
            templateVersionName = "V1",
            templateVariables = variables
        )
    }

    @Test
    fun constraintInstanceYamlExportFiltersGroupNullOverridesAndVariablesTemplateTest() {
        val variables = listOf(
            TemplateVariable(key = "GROUP_VAR", value = null, allowModifyAtStartup = true),
            TemplateVariable(key = "OWN_VAR", value = null, allowModifyAtStartup = true)
        )
        val publicVarGroups = listOf(
            PublicVarGroupRef.create(groupName = "group_a", overrideValues = mapOf("A" to "custom"))
        )
        val expandedModel = model(
            params = listOf(param("GROUP_VAR", varGroupName = "group_a"), param("OWN_VAR")),
            publicVarGroups = publicVarGroups,
            template = descriptor(variables)
        )
        val expandedExtends = modelTransfer.makeExtend(expandedModel)?.template as ExtendsTemplate
        Assertions.assertEquals(setOf("OWN_VAR"), expandedExtends.variables?.keys)
        Assertions.assertEquals(true, expandedExtends.variables?.get("OWN_VAR")?.allowModifyAtStartup)
        Assertions.assertNull(modelTransfer.buildVariablesYaml(expandedModel))

        // params 未展开时也能识别组变量并过滤
        val unexpandedModel = model(
            params = listOf(param("OWN_VAR")),
            publicVarGroups = publicVarGroups,
            template = descriptor(variables)
        )
        val unexpandedExtends = modelTransfer.makeExtend(unexpandedModel)?.template as ExtendsTemplate
        Assertions.assertEquals(setOf("OWN_VAR"), unexpandedExtends.variables?.keys)
        Assertions.assertEquals(true, unexpandedExtends.variables?.get("OWN_VAR")?.allowModifyAtStartup)
    }

    @Test
    fun freePipelineExportsVariablesTemplateValuesTest() {
        val publicVarGroups = listOf(
            PublicVarGroupRef.create(groupName = "group_a", versionName = "v2", overrideValues = mapOf("A" to "custom"))
        )
        val model = model(
            params = listOf(param("OWN_VAR")),
            publicVarGroups = publicVarGroups
        )

        val variables = modelTransfer.buildVariablesYaml(model)!!
        val templates = variables["template"] as List<*>
        Assertions.assertEquals(1, templates.size)
        val template = templates[0] as VariableTemplate
        Assertions.assertEquals("group_a", template.name)
        Assertions.assertEquals("v2", template.version)
        Assertions.assertEquals(mapOf("A" to "custom"), template.overrideValues)
    }
}
