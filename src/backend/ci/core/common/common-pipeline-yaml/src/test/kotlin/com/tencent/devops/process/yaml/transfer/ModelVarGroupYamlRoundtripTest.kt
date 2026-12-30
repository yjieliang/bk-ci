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

import com.fasterxml.jackson.core.type.TypeReference
import com.tencent.devops.common.client.Client
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.TemplateInstanceDescriptor
import com.tencent.devops.common.pipeline.container.NormalContainer
import com.tencent.devops.common.pipeline.container.Stage
import com.tencent.devops.common.pipeline.container.TriggerContainer
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.enums.TemplateRefType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.common.pipeline.pojo.TemplateVariable
import com.tencent.devops.common.pipeline.pojo.setting.PipelineSetting
import com.tencent.devops.process.yaml.pojo.YamlVersion
import com.tencent.devops.process.yaml.pojo.TemplatePath
import com.tencent.devops.process.yaml.transfer.aspect.PipelineTransferAspectWrapper
import com.tencent.devops.process.yaml.transfer.pojo.ModelTransferInput
import com.tencent.devops.process.yaml.transfer.pojo.TemplateModelTransferInput
import com.tencent.devops.process.yaml.transfer.pojo.YamlTransferInput
import com.tencent.devops.process.yaml.transfer.schema.CodeSchemaCheck
import com.tencent.devops.process.yaml.v3.models.ExtendsTemplate
import com.tencent.devops.process.yaml.v3.models.IPreTemplateScriptBuildYamlParser
import com.tencent.devops.process.yaml.v3.models.stage.PreStage
import com.tencent.devops.process.yaml.v3.parsers.template.YamlTemplate
import com.tencent.devops.process.yaml.v3.parsers.template.YamlTemplateConf
import io.mockk.every
import io.mockk.mockk
import java.util.LinkedList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 真实 ModelTransfer / TemplateModelTransfer 的 Model <-> YAML 完整双向转换与 Schema、mergeYaml 链路验证。
 */
class ModelVarGroupYamlRoundtripTest {

    private val modelStage: StageTransfer = mockk(relaxed = true)
    private val elementTransfer: ElementTransfer = mockk(relaxed = true)
    private val variableTransfer = VariableTransfer()
    private val client: Client = mockk(relaxed = true)
    private val transferCache: TransferCacheService = mockk(relaxed = true)

    private val modelTransfer = ModelTransfer(
        client = client,
        modelStage = modelStage,
        elementTransfer = elementTransfer,
        variableTransfer = variableTransfer,
        transferCache = transferCache
    )

    private val templateModelTransfer = TemplateModelTransfer(
        client = client,
        modelStage = modelStage,
        elementTransfer = elementTransfer,
        variableTransfer = variableTransfer,
        transferCache = transferCache,
        modelTransfer = modelTransfer
    )

    private val codeSchemaCheck = CodeSchemaCheck(mockk(relaxed = true))

    init {
        every { elementTransfer.baseTriggers2yaml(any(), any(), any(), any(), any()) } returns null
        every { elementTransfer.scmTriggers2Yaml(any(), any(), any()) } returns emptyMap()
        every { elementTransfer.tapdTriggers2Yaml(any(), any()) } returns emptyList()
        every { elementTransfer.registryTriggers2Yaml(any(), any(), any()) } returns emptyList()
        val preStage = PreStage(
            name = "build-stage",
            jobs = linkedMapOf(),
            checkIn = null,
            checkOut = null
        )
        every { modelStage.model2YamlStage(any(), any(), any(), any(), any()) } returns preStage
        every { modelStage.yaml2TriggerStage(any(), any()) } returns Stage(
            id = "1", name = "trigger", containers = mutableListOf(TriggerContainer(params = mutableListOf()))
        )
        every { modelStage.yaml2Stage(any(), any(), any()) } returns Stage(
            id = "2", name = "build-stage", containers = mutableListOf(NormalContainer())
        )
    }

    private fun param(id: String, varGroupName: String? = null, defaultValue: Any = "d") = BuildFormProperty(
        id = id,
        name = id,
        required = true,
        constant = false,
        type = BuildFormPropertyType.STRING,
        defaultValue = defaultValue,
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

    private fun modelOf(
        params: List<BuildFormProperty>,
        refs: List<PublicVarGroupRef>?,
        template: TemplateInstanceDescriptor? = null
    ): Model {
        val triggerStage = Stage(
            id = "stage-1",
            name = "trigger",
            containers = listOf(TriggerContainer(params = params.toMutableList()))
        )
        val buildStage = Stage(
            id = "stage-2",
            name = "build-stage",
            containers = mutableListOf(NormalContainer())
        )
        return Model(
            name = "demo-pipeline",
            desc = "desc",
            stages = listOf(triggerStage, buildStage),
            projectId = "proj-1",
            pipelineId = if (template == null) "p-1" else null,
            templateId = template?.templateId,
            template = template,
            publicVarGroups = refs
        )
    }

    private fun modelTransferInput(model: Model): ModelTransferInput = ModelTransferInput(
        userId = "tester",
        model = model,
        setting = PipelineSetting(projectId = "proj-1", pipelineId = "p-1", pipelineName = "demo-pipeline", desc = "desc", pipelineAsCodeSettings = null),
        pipelineInfo = null,
        version = YamlVersion.V3_0,
        aspectWrapper = PipelineTransferAspectWrapper(LinkedList())
    )

    private fun loadYamlAsProduction(yamlStr: String): IPreTemplateScriptBuildYamlParser {
        val pYml = TransferMapper.getObjectMapper()
            .readValue(yamlStr, object : TypeReference<IPreTemplateScriptBuildYamlParser>() {})
        pYml.replaceTemplate { templateFilter ->
            YamlTemplate(
                yamlObject = templateFilter,
                filePath = TemplatePath("TEMPLATE_ROOT_FILE"),
                extraParameters = this,
                getTemplateMethod = { _ -> throw UnsupportedOperationException("no external template in test") },
                nowRepo = null,
                repo = null,
                resourcePoolMapExt = null,
                conf = YamlTemplateConf(useOldParametersExpression = false)
            ).replace()
        }
        return pYml
    }

    @Test
    fun freePipelineModelYamlRoundtripWithValuesAndSchemaTest() {
        val refs = listOf(
            PublicVarGroupRef.create(
                groupName = "group_a",
                versionName = "v2",
                overrideValues = mapOf("IMAGE" to "bkci/ci:custom", "EMPTY_VAL" to "", "FLAG" to false)
            ),
            PublicVarGroupRef.create(groupName = "group_no_override", versionName = null, overrideValues = emptyMap())
        )
        val model = modelOf(
            params = listOf(param("IMAGE", "group_a"), param("LOCAL_A", null, "local-default")),
            refs = refs
        )
        val yamlObj = modelTransfer.model2yaml(modelTransferInput(model))
        val yamlStr = TransferMapper.toYaml(yamlObj)
        assertTrue(yamlStr.contains("overrideValues:"))
        assertTrue(yamlStr.contains("EMPTY_VAL"))
        // 无单独保存值的组不输出 overrideValues 字段（follow 组 overrideValues 为空）
        codeSchemaCheck.check(yamlStr)

        val loaded = loadYamlAsProduction(yamlStr)
        val backModel = modelTransfer.yaml2Model(
            YamlTransferInput(
                userId = "tester",
                projectCode = "proj-1",
                pipelineInfo = null,
                yamlFileName = null,
                yaml = loaded,
                aspectWrapper = PipelineTransferAspectWrapper(LinkedList())
            )
        )
        val backRefs = backModel.publicVarGroups.orEmpty().associateBy { it.groupName }
        assertEquals(setOf("group_a", "group_no_override"), backRefs.keys)
        assertEquals("v2", backRefs["group_a"]?.versionName)
        val backValues = backRefs["group_a"]?.overrideValues.orEmpty()
        assertEquals("bkci/ci:custom", backValues["IMAGE"])
        assertEquals("", backValues["EMPTY_VAL"])
        assertEquals(false, backValues["FLAG"])
        assertTrue(backRefs["group_no_override"]?.overrideValues.isNullOrEmpty())

        // 导出 -> 回解 -> 再导出的 overrideValues 结构保持一致（幂等）
        val secondYaml = TransferMapper.toYaml(modelTransfer.model2yaml(modelTransferInput(backModel)))
        codeSchemaCheck.check(secondYaml)
        val loaded2 = loadYamlAsProduction(secondYaml)
        assertEquals(loaded.formatVariableTemplates(), loaded2.formatVariableTemplates())
    }

    @Test
    fun constraintInstanceModelYamlRoundtripOnlyExtendsVariablesTest() {
        val template = TemplateInstanceDescriptor(
            templateRefType = TemplateRefType.ID,
            templateId = "tpl-1",
            templateVersionName = "V3",
            templateVariables = listOf(
                TemplateVariable(key = "GROUP_VAR", value = null, allowModifyAtStartup = true),
                TemplateVariable(key = "INST_OWN", value = "inst-custom", allowModifyAtStartup = true)
            )
        )
        val model = modelOf(
            params = listOf(param("GROUP_VAR", "group_a"), param("INST_OWN", null)),
            refs = listOf(PublicVarGroupRef.create(groupName = "group_a", overrideValues = mapOf("GROUP_VAR" to "should-not-export"))),
            template = template
        )
        val yamlObj = modelTransfer.model2yaml(modelTransferInput(model))
        val v3Parser = yamlObj as com.tencent.devops.process.yaml.v3.models.PreTemplateScriptBuildYamlV3Parser
        assertNull(v3Parser.variables, "约束实例不输出 variables.template")
        val yamlStr = TransferMapper.toYaml(yamlObj)
        codeSchemaCheck.check(yamlStr)

        val loaded = loadYamlAsProduction(yamlStr)
        val backModel = modelTransfer.yaml2Model(
            YamlTransferInput(
                userId = "tester",
                projectCode = "proj-1",
                pipelineInfo = null,
                yamlFileName = null,
                yaml = loaded,
                aspectWrapper = PipelineTransferAspectWrapper(LinkedList())
            )
        )
        assertTrue(backModel.publicVarGroups.isNullOrEmpty(), "约束实例回解不还原 publicVarGroups（只由 extends 表达）")
        val tVars = backModel.template?.templateVariables.orEmpty()
        val instOwn = tVars.firstOrNull { it.key == "INST_OWN" }
        assertNotNull(instOwn)
        assertEquals("inst-custom", instOwn?.value)
        // GROUP_VAR 的实例值为 null 被 makeExtend 过滤未导出，回解模板列表里没有它的非空覆盖
        assertTrue(tVars.none { it.key == "GROUP_VAR" && it.value != null })
    }

    @Test
    fun mergeYamlProductionChainKeepsTemplateValuesTest() {
        val oldYaml = """
            version: v3.0
            name: old-name
            # 用户原有注释保留测试
            variables:
              template:
                - name: group_old
                  overrideValues:
                    OLD_KEY: old_value
              LOCAL_A: local_old
        """.trimIndent()
        val model = modelOf(
            params = listOf(param("LOCAL_A", null, "local_new")),
            refs = listOf(
                PublicVarGroupRef.create(groupName = "group_a", versionName = "v5", overrideValues = mapOf("IMAGE" to "new-img"))
            )
        )
        val newYaml = TransferMapper.toYaml(modelTransfer.model2yaml(modelTransferInput(model)))
        val merged = TransferMapper.mergeYaml(oldYaml, newYaml)
        codeSchemaCheck.check(merged)
        val loaded = loadYamlAsProduction(merged)
        val templates = loaded.formatVariableTemplates()
        assertEquals(1, templates.size)
        assertEquals("group_a", templates[0].name)
        assertEquals("v5", templates[0].version)
        assertEquals(mapOf("IMAGE" to "new-img"), templates[0].overrideValues)
        assertTrue(merged.contains("用户原有注释保留测试"))
        assertFalse(merged.contains("group_old"))
    }

    @Test
    fun templateModelTransferRoundtripValuesTest() {
        val templateModel = modelOf(
            params = listOf(param("IMAGE", "group_a")),
            refs = listOf(PublicVarGroupRef.create(groupName = "group_a", versionName = "v1", overrideValues = mapOf("IMAGE" to "tpl-override")))
        )
        val yamlObj = templateModelTransfer.templateModel2yaml(
            TemplateModelTransferInput(
                userId = "tester",
                projectId = "proj-1",
                model = templateModel,
                setting = PipelineSetting(projectId = "proj-1", pipelineName = "tpl", pipelineAsCodeSettings = null),
                version = YamlVersion.V3_0,
                aspectWrapper = PipelineTransferAspectWrapper(LinkedList())
            )
        )
        val yamlStr = TransferMapper.toYaml(yamlObj)
        codeSchemaCheck.check(yamlStr)
        val loaded = loadYamlAsProduction(yamlStr)
        val back = templateModelTransfer.yaml2TemplateModel(
            YamlTransferInput(
                userId = "tester",
                projectCode = "proj-1",
                pipelineInfo = null,
                yamlFileName = null,
                yaml = loaded,
                aspectWrapper = PipelineTransferAspectWrapper(LinkedList())
            )
        ) as Model
        val ref = back.publicVarGroups.orEmpty().singleOrNull { it.groupName == "group_a" }
        assertNotNull(ref)
        assertEquals("v1", ref?.versionName)
        assertEquals(mapOf("IMAGE" to "tpl-override"), ref?.overrideValues)
    }
}
