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

package com.tencent.devops.process.service.pipeline

import com.tencent.devops.common.api.exception.ErrorCodeException
import com.tencent.devops.common.api.util.JsonUtil
import com.tencent.devops.common.client.Client
import com.tencent.devops.common.event.dispatcher.SampleEventDispatcher
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.container.NormalContainer
import com.tencent.devops.common.pipeline.container.Stage
import com.tencent.devops.common.pipeline.container.TriggerContainer
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.enums.ChannelCode
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.BuildFormValue
import com.tencent.devops.common.pipeline.pojo.PipelineModelAndSetting
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.common.pipeline.pojo.setting.PipelineSetting
import com.tencent.devops.common.pipeline.pojo.transfer.TransferActionType
import com.tencent.devops.common.pipeline.pojo.transfer.TransferBody
import com.tencent.devops.common.pipeline.pojo.transfer.TransferResponse
import com.tencent.devops.common.redis.RedisOperation
import com.tencent.devops.common.service.utils.SpringContextUtil
import com.tencent.devops.process.dao.VarRefDetailDao
import com.tencent.devops.process.dao.`var`.PublicVarDao
import com.tencent.devops.process.dao.`var`.PublicVarGroupDao
import com.tencent.devops.process.dao.`var`.PublicVarGroupReferInfoDao
import com.tencent.devops.process.dao.`var`.PublicVarGroupVersionSummaryDao
import com.tencent.devops.process.dao.`var`.PublicVarVersionSummaryDao
import com.tencent.devops.process.dao.yaml.PipelineYamlInfoDao
import com.tencent.devops.process.engine.dao.PipelineInfoDao
import com.tencent.devops.process.engine.dao.template.TemplateDao
import com.tencent.devops.process.engine.dao.template.TemplatePipelineDao
import com.tencent.devops.process.engine.pojo.PipelineInfo
import com.tencent.devops.process.engine.service.PipelineInfoService
import com.tencent.devops.process.pojo.`var`.enums.PublicVarTypeEnum
import com.tencent.devops.process.pojo.`var`.po.PublicVarGroupPO
import com.tencent.devops.process.pojo.`var`.po.PublicVarPO
import com.tencent.devops.process.service.`var`.PublicVarGroupReferCountService
import com.tencent.devops.process.service.`var`.PublicVarGroupReferManageService
import com.tencent.devops.process.yaml.transfer.ElementTransfer
import com.tencent.devops.process.yaml.transfer.StageTransfer
import com.tencent.devops.process.yaml.transfer.TemplateModelTransfer
import com.tencent.devops.process.yaml.transfer.TransferCacheService
import com.tencent.devops.process.yaml.transfer.TransferMapper
import com.tencent.devops.process.yaml.transfer.VariableTransfer
import com.tencent.devops.process.yaml.transfer.YamlIndexService
import com.tencent.devops.process.yaml.transfer.schema.CodeSchemaCheck
import com.tencent.devops.process.yaml.v3.models.stage.PreStage
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDateTime
import java.util.LinkedList
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationContext

/**
 * 跨层整合测试：真实 PipelineTransferYamlService + 真实 PublicVarGroupReferManageService
 * + 真实 ModelTransfer/TemplateModelTransfer + 真实 CodeSchemaCheck(ci.json)，仅 mock DAO / SpringContext。
 */
class PipelineTransferYamlServiceVarGroupITTest {

    private val dslContext: DSLContext = mockk(relaxed = true)
    private val publicVarGroupDao: PublicVarGroupDao = mockk(relaxed = true)
    private val publicVarDao: PublicVarDao = mockk(relaxed = true)
    private val pipelineInfoDao: PipelineInfoDao = mockk(relaxed = true)

    private val groupVars = mutableMapOf<String, MutableList<BuildFormProperty>>()

    private lateinit var referManageService: PublicVarGroupReferManageService
    private lateinit var transferService: PipelineTransferYamlService

    private val springContextField = SpringContextUtil::class.java.getDeclaredField("applicationContext").apply {
        isAccessible = true
    }

    @BeforeEach
    fun setupSpringAndStubs() {
        val appContext: ApplicationContext = mockk(relaxed = true)
        every { appContext.getBean(DSLContext::class.java) } returns dslContext
        springContextField.set(null, appContext)

        val client: Client = mockk(relaxed = true)
        val modelStage: StageTransfer = mockk(relaxed = true)
        val elementTransfer: ElementTransfer = mockk(relaxed = true)
        val variableTransfer = VariableTransfer()
        val transferCache: TransferCacheService = mockk(relaxed = true)

        every { elementTransfer.baseTriggers2yaml(any(), any(), any(), any(), any()) } returns null
        every { elementTransfer.scmTriggers2Yaml(any(), any(), any()) } returns emptyMap()
        every { elementTransfer.tapdTriggers2Yaml(any(), any()) } returns emptyList()
        every { elementTransfer.registryTriggers2Yaml(any(), any(), any()) } returns emptyList()
        val preStage = PreStage(name = "build-stage", jobs = linkedMapOf(), checkIn = null, checkOut = null)
        every { modelStage.model2YamlStage(any(), any(), any(), any(), any()) } returns preStage
        every { modelStage.yaml2TriggerStage(any(), any()) } answers {
            val yIn = arg<com.tencent.devops.process.yaml.transfer.pojo.YamlTransferInput>(0)
            val idx = arg<Int>(1)
            val localParams = runCatching { variableTransfer.makeVariableFromYaml(yIn.yaml.formatVariables()) }
                .getOrDefault(emptyList())
            Stage(
                id = idx.toString(),
                name = "trigger",
                containers = mutableListOf(TriggerContainer(params = localParams.toMutableList()))
            )
        }
        every { modelStage.yaml2Stage(any(), any(), any()) } returns Stage(
            id = "2", name = "build-stage", containers = mutableListOf(NormalContainer())
        )

        val modelTransfer = com.tencent.devops.process.yaml.transfer.ModelTransfer(
            client = client,
            modelStage = modelStage,
            elementTransfer = elementTransfer,
            variableTransfer = variableTransfer,
            transferCache = transferCache
        )
        val templateModelTransfer = TemplateModelTransfer(
            client = client,
            modelStage = modelStage,
            elementTransfer = elementTransfer,
            variableTransfer = variableTransfer,
            transferCache = transferCache,
            modelTransfer = modelTransfer
        )

        referManageService = PublicVarGroupReferManageService(
            dslContext = dslContext,
            publicVarGroupDao = publicVarGroupDao,
            client = client,
            publicVarGroupReferInfoDao = mockk<PublicVarGroupReferInfoDao>(relaxed = true),
            publicVarGroupVersionSummaryDao = mockk<PublicVarGroupVersionSummaryDao>(relaxUnitFun = true),
            publicVarVersionSummaryDao = mockk<PublicVarVersionSummaryDao>(relaxUnitFun = true),
            templatePipelineDao = mockk<TemplatePipelineDao>(relaxed = true),
            templateDao = mockk<TemplateDao>(relaxed = true),
            publicVarDao = publicVarDao,
            sampleEventDispatcher = mockk<SampleEventDispatcher>(relaxed = true),
            publicVarGroupReferCountService = mockk<PublicVarGroupReferCountService>(relaxed = true),
            varRefDetailDao = mockk<VarRefDetailDao>(relaxed = true),
            redisOperation = mockk<RedisOperation>(relaxed = true)
        )

        transferService = PipelineTransferYamlService(
            dslContext = dslContext,
            modelTransfer = modelTransfer,
            templateModelTransfer = templateModelTransfer,
            elementTransfer = elementTransfer,
            pipelineSettingVersionService = mockk(relaxed = true),
            pipelineInfoDao = pipelineInfoDao,
            yamlIndexService = mockk<YamlIndexService>(relaxed = true),
            pipelineYamlInfoDao = mockk<PipelineYamlInfoDao>(relaxed = true),
            client = client,
            yamlSchemaCheck = CodeSchemaCheck(mockk(relaxed = true)),
            pipelineInfoService = mockk<PipelineInfoService>(relaxed = true),
            publicVarGroupReferManageService = referManageService,
            transferCacheService = transferCache
        )

        val pi = mockk<PipelineInfo>(relaxed = true)
        every { pi.channelCode } returns ChannelCode.BS
        every { pi.projectId } returns PROJECT
        every { pi.pipelineId } returns PIPELINE_ID
        every { pipelineInfoDao.convert(any(), isNull()) } returns pi

        // 按 groupVars 动态返回变量组记录与变量定义（模拟组发布后定义实时变化）
        every { publicVarGroupDao.listGroupsNameByProjectId(any(), any()) } answers { groupVars.keys.toList() }
        every { publicVarGroupDao.batchGetRecordsByGroupNameAndVersion(any(), any(), any()) } answers {
            val pairs = arg<List<Pair<String, Int?>>>(2)
            pairs.mapNotNull { (gName, _) ->
                if (groupVars.containsKey(gName)) groupPO(gName, 1) else null
            }
        }
        every { publicVarDao.batchListVarsByGroupNameAndVersion(any(), any(), any()) } answers {
            val pairs = arg<List<Pair<String, Int>>>(2)
            pairs.flatMap { (gName, vNum) ->
                groupVars[gName].orEmpty().map { v -> varPO(gName, vNum, v) }
            }
        }
        every { publicVarGroupDao.getRecordByGroupName(any(), any(), any(), any(), any()) } answers {
            val gName = arg<String>(2)
            if (groupVars.containsKey(gName)) groupPO(gName, 1) else null
        }
        every { publicVarDao.listVarByGroupName(any(), any(), any(), any(), isNull()) } answers {
            val gName = arg<String>(2)
            groupVars[gName].orEmpty().map { v -> varPO(gName, 1, v) }
        }
        every { publicVarDao.listVarByGroupName(any(), any(), any(), any(), isNull(inverse = true)) } answers {
            val gName = arg<String>(2)
            val filterNames = arg<List<String>?>(4)?.toSet()
            groupVars[gName].orEmpty().filter { filterNames == null || it.id in filterNames }.map { v -> varPO(gName, 1, v) }
        }
    }

    @AfterEach
    fun clearSpringContext() {
        springContextField.set(null, null)
    }

    private fun prop(
        id: String,
        defaultValue: Any = "d",
        type: BuildFormPropertyType = BuildFormPropertyType.STRING,
        options: List<String>? = null,
        constant: Boolean? = false,
        varGroupName: String? = null
    ) = BuildFormProperty(
        id = id,
        name = id,
        required = true,
        constant = constant,
        type = type,
        defaultValue = defaultValue,
        options = options?.map { BuildFormValue(key = it, value = it) },
        desc = null,
        repoHashId = null,
        relativePath = null,
        scmType = null,
        containerType = null,
        glob = null,
        properties = null,
        varGroupName = varGroupName
    )

    private fun groupPO(groupName: String, version: Int): PublicVarGroupPO {
        val now = LocalDateTime.now()
        return PublicVarGroupPO(
            id = version.toLong(), projectId = PROJECT, groupName = groupName, varCount = groupVars[groupName]?.size ?: 1,
            version = version, versionName = "v$version", latestFlag = true,
            creator = "tester", modifier = "tester", createTime = now, updateTime = now
        )
    }

    private fun varPO(groupName: String, version: Int, prop: BuildFormProperty): PublicVarPO {
        val now = LocalDateTime.now()
        return PublicVarPO(
            id = 1L, projectId = PROJECT, varName = prop.id, alias = prop.id,
            type = PublicVarTypeEnum.VARIABLE, valueType = prop.type, defaultValue = prop.defaultValue,
            desc = prop.desc, groupName = groupName, version = version,
            buildFormProperty = JsonUtil.toJson(prop), creator = "tester", modifier = "tester",
            createTime = now, updateTime = now
        )
    }

    private fun modelWith(params: List<BuildFormProperty>, refs: List<PublicVarGroupRef>) = Model(
        name = "it-pipeline", desc = null,
        stages = listOf(
            Stage(id = "stage-1", name = "trigger", containers = listOf(TriggerContainer(params = params.toMutableList()))),
            Stage(id = "stage-2", name = "build-stage", containers = mutableListOf(NormalContainer()))
        ),
        projectId = PROJECT, pipelineId = PIPELINE_ID, publicVarGroups = refs
    )

    private fun setting() = PipelineSetting(
        projectId = PROJECT, pipelineId = PIPELINE_ID, pipelineName = "it-pipeline", pipelineAsCodeSettings = null
    )

    private fun exportYaml(model: Model, oldYaml: String = ""): String {
        val resp: TransferResponse = transferService.transfer(
            userId = "tester",
            projectId = PROJECT,
            pipelineId = PIPELINE_ID,
            actionType = TransferActionType.FULL_MODEL2YAML,
            data = TransferBody(modelAndSetting = PipelineModelAndSetting(model, setting()), oldYaml = oldYaml)
        )
        return requireNotNull(resp.yamlWithVersion?.yamlStr)
    }

    private fun importYaml(yaml: String, previousYaml: String? = null, oldGroups: List<PublicVarGroupRef>? = null): Model {
        val resp = transferService.transfer(
            userId = "tester",
            projectId = PROJECT,
            pipelineId = PIPELINE_ID,
            actionType = TransferActionType.FULL_YAML2MODEL,
            data = TransferBody(
                oldYaml = yaml,
                previousYaml = previousYaml,
                oldPublicVarGroups = oldGroups
            )
        )
        return resp.modelAndSetting!!.model
    }

    @Test
    fun groupPublishInvalidationSurvivesYamlSaveSyncAndRelaxesRecoversTest() {
        groupVars["g_build"] = mutableListOf(
            prop("ENV", defaultValue = "dev", type = BuildFormPropertyType.ENUM, options = listOf("dev", "test", "prod")),
            prop("IMAGE", defaultValue = "img:1")
        )
        val refs = listOf(
            PublicVarGroupRef.create(
                groupName = "g_build",
                overrideValues = mapOf("ENV" to "test", "IMAGE" to "img:custom")
            )
        )
        val model = modelWith(
            params = listOf(prop("ENV", "dev", varGroupName = "g_build"), prop("IMAGE", "img:1", varGroupName = "g_build"), prop("OWN")),
            refs = refs
        )
        val yamlV1 = exportYaml(model)
        assertTrue(yamlV1.contains("overrideValues:"))

        // 模拟变量组发布：ENV 选项收窄为 prod，原覆盖 test 失效
        groupVars["g_build"]!![0] = prop("ENV", defaultValue = "prod", type = BuildFormPropertyType.ENUM, options = listOf("prod"))
        // 导出当前模型再经 YAML2Model 保存（用户保存草稿/同步链路）
        val yamlDraft = exportYaml(model)
        val afterInvalidSave = importYaml(yamlDraft, previousYaml = yamlV1, oldGroups = refs)

        val valuesAfter = afterInvalidSave.publicVarGroups.orEmpty().first { it.groupName == "g_build" }.overrideValues.orEmpty()
        assertEquals("test", valuesAfter["ENV"], "M12/M8：失效原配置不能在 YAML 同步保存时被删")
        assertEquals("img:custom", valuesAfter["IMAGE"])
        val envParam = afterInvalidSave.getTriggerParams().first { it.id == "ENV" && it.varGroupName == "g_build" }
        assertEquals("prod", envParam.defaultValue, "失效覆盖值暂不生效，使用变量组当前默认值")

        // 再次用保存后的 YAML 重复同步（存量失效重复同步幂等保留）
        val repeatImport = importYaml(yamlDraft, previousYaml = yamlDraft, oldGroups = afterInvalidSave.publicVarGroups)
        val repeatValues = repeatImport.publicVarGroups.orEmpty().first { it.groupName == "g_build" }.overrideValues.orEmpty()
        assertEquals("test", repeatValues["ENV"])

        // 模拟变量组放宽约束恢复包含 test：下次同步自动恢复
        groupVars["g_build"]!![0] = prop("ENV", defaultValue = "dev", type = BuildFormPropertyType.ENUM, options = listOf("dev", "test", "prod"))
        val yamlAfterRelax = exportYaml(afterInvalidSave, oldYaml = yamlDraft)
        val afterRelax = importYaml(yamlAfterRelax, previousYaml = yamlDraft, oldGroups = afterInvalidSave.publicVarGroups)
        val envRelax = afterRelax.getTriggerParams().first { it.id == "ENV" && it.varGroupName == "g_build" }
        assertEquals("test", envRelax.defaultValue, "M8：放宽约束后保留的原覆盖值 test 恢复生效")
    }

    @Test
    fun legacyYamlMigrationAndExplicitRemovalThroughServiceTest() {
        groupVars["g_build"] = mutableListOf(prop("IMAGE", defaultValue = "img:group-default"))
        val oldRefs = listOf(PublicVarGroupRef.create(groupName = "g_build", overrideValues = mapOf("IMAGE" to "img:old-saved")))
        val baseModel = modelWith(
            params = listOf(prop("IMAGE", "img:group-default", varGroupName = "g_build")),
            refs = oldRefs
        )
        val yamlWithValues = exportYaml(baseModel)
        // 手工去掉 overrideValues 块模拟旧版无 overrideValues YAML
        val legacyYaml = """
            version: v3.0
            name: legacy
            variables:
              template:
                - name: g_build
            """.trimIndent()
        assertTrue(yamlWithValues.contains("overrideValues:"))

        // 1. 首次迁移（previousYaml=null）：旧 YAML 无 overrideValues -> 回填保留旧单独设置值
        val migrated = importYaml(legacyYaml, previousYaml = null, oldGroups = oldRefs)
        assertEquals("img:old-saved", migrated.publicVarGroups.orEmpty().first().overrideValues.orEmpty()["IMAGE"])
        val migratedParam = migrated.getTriggerParams().first { it.id == "IMAGE" }
        assertEquals("img:old-saved", migratedParam.defaultValue)

        // 2. 上一次 YAML 显式写过 overrideValues（传入 previousYaml=yamlWithValues），本次删掉 overrideValues 字段 -> 主动清空回跟随
        val cleared = importYaml(legacyYaml, previousYaml = yamlWithValues, oldGroups = oldRefs)
        assertTrue(cleared.publicVarGroups.orEmpty().first().overrideValues.isNullOrEmpty())
        val clearedParam = cleared.getTriggerParams().first { it.id == "IMAGE" && it.varGroupName == "g_build" }
        assertEquals("img:group-default", clearedParam.defaultValue)
    }

    @Test
    fun localConflictSurvivesModelYamlExportAndReopenImportTest() {
        groupVars["g_java"] = mutableListOf(
            prop("MAVEN_OPTS", defaultValue = "-Xmx1g"),
            prop("JDK_VERSION", defaultValue = "17")
        )
        // 初始 params 已有本地 MAVEN_OPTS，引用组 g_java（按 M3 不引入同名组变量）
        val localMaven = prop("MAVEN_OPTS", defaultValue = "-Xmx4g")
        val model = modelWith(
            params = listOf(localMaven),
            refs = listOf(PublicVarGroupRef.create(groupName = "g_java", overrideValues = emptyMap()))
        )
        // 先走一次真实展开服务确认本地同名不引入
        referManageService.addPublicVarGroupsToParams(model, PROJECT, "tester")

        val yaml = exportYaml(model)
        // 重开流水线：YAML -> Model（内部走 validateVarGroupReferences + normalize + addPublicVarGroupsToParams）
        val reopened = importYaml(yaml, previousYaml = yaml, oldGroups = model.publicVarGroups)
        assertTrue(reopened.publicVarGroups.orEmpty().any { it.groupName == "g_java" }, "组引用保留")

        val mavenList = reopened.getTriggerParams().filter { it.id == "MAVEN_OPTS" }
        assertEquals(1, mavenList.size, "本地同名变量在保存重开后不得出现重复参数")
        assertNull(mavenList[0].varGroupName)
        assertEquals("-Xmx4g", mavenList[0].defaultValue, "本地取值不被组覆盖")

        val jdkList = reopened.getTriggerParams().filter { it.id == "JDK_VERSION" }
        assertEquals(1, jdkList.size)
        assertEquals("g_java", jdkList[0].varGroupName)
    }

    @Test
    fun crossGroupConflictStillRejectedInFullYamlImportChainTest() {
        groupVars["g_a"] = mutableListOf(prop("SAME_KEY", defaultValue = "1"))
        groupVars["g_b"] = mutableListOf(prop("SAME_KEY", defaultValue = "2"))
        val badYaml = """
            version: v3.0
            name: conflict-yaml
            variables:
              template:
                - name: g_a
                - name: g_b
        """.trimIndent()
        assertThrows(ErrorCodeException::class.java) {
            importYaml(badYaml)
        }
    }

    private companion object {
        private const val PROJECT = "proj-1"
        private const val PIPELINE_ID = "p-1"
    }
}
