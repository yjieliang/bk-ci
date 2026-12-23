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

package com.tencent.devops.process.service.`var`

import com.tencent.devops.common.api.util.JsonUtil
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.container.Stage
import com.tencent.devops.common.pipeline.container.TriggerContainer
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.enums.PublicVarGroupReferenceTypeEnum
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.process.dao.`var`.PublicVarDao
import com.tencent.devops.process.dao.`var`.PublicVarGroupDao
import com.tencent.devops.process.engine.dao.PipelineResourceDao
import com.tencent.devops.process.engine.dao.PipelineResourceVersionDao
import com.tencent.devops.process.engine.dao.template.TemplatePipelineDao
import com.tencent.devops.process.pojo.`var`.VarGroupModelRemoveReq
import com.tencent.devops.process.pojo.`var`.VarGroupModelReplaceReq
import com.tencent.devops.process.pojo.`var`.enums.PublicVarTypeEnum
import com.tencent.devops.process.pojo.`var`.po.PublicVarGroupPO
import com.tencent.devops.process.pojo.`var`.po.PublicVarPO
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDateTime
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class PublicVarGroupModelTransformServiceTest {

    private val dslContext: DSLContext = mockk(relaxed = true)
    private val publicVarGroupDao: PublicVarGroupDao = mockk(relaxed = true)
    private val publicVarDao: PublicVarDao = mockk(relaxed = true)
    private val templatePipelineDao: TemplatePipelineDao = mockk(relaxed = true)
    private val pipelineResourceVersionDao: PipelineResourceVersionDao = mockk(relaxed = true)
    private val pipelineResourceDao: PipelineResourceDao = mockk(relaxed = true)

    private val service = PublicVarGroupModelTransformService(
        dslContext = dslContext,
        publicVarGroupDao = publicVarGroupDao,
        publicVarDao = publicVarDao,
        templatePipelineDao = templatePipelineDao,
        pipelineResourceVersionDao = pipelineResourceVersionDao,
        pipelineResourceDao = pipelineResourceDao
    )

    private fun param(
        id: String,
        varGroupName: String? = null,
        defaultValue: String = "",
        type: BuildFormPropertyType = BuildFormPropertyType.STRING,
        required: Boolean = true,
        constant: Boolean? = false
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
        properties = null,
        varGroupName = varGroupName
    )

    private fun model(params: List<BuildFormProperty>, refs: List<PublicVarGroupRef>): Model {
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
            publicVarGroups = refs
        )
    }

    private fun groupPO(groupName: String, version: Int): PublicVarGroupPO {
        val now = LocalDateTime.now()
        return PublicVarGroupPO(
            id = version.toLong(),
            projectId = "project",
            groupName = groupName,
            varCount = 1,
            version = version,
            versionName = "v$version",
            latestFlag = true,
            creator = "tester",
            modifier = "tester",
            createTime = now,
            updateTime = now
        )
    }

    private fun varPO(
        groupName: String,
        version: Int,
        id: String,
        defaultValue: String,
        type: BuildFormPropertyType = BuildFormPropertyType.STRING
    ): PublicVarPO {
        val now = LocalDateTime.now()
        val prop = param(id = id, defaultValue = defaultValue, type = type)
        return PublicVarPO(
            id = 1L,
            projectId = "project",
            varName = id,
            alias = id,
            type = PublicVarTypeEnum.VARIABLE,
            valueType = type,
            defaultValue = defaultValue,
            desc = null,
            groupName = groupName,
            version = version,
            buildFormProperty = JsonUtil.toJson(prop),
            creator = "tester",
            modifier = "tester",
            createTime = now,
            updateTime = now
        )
    }

    @Test
    fun removeGroupKeepsReferencedVariablesForExpressionFormsTest() {
        every {
            publicVarGroupDao.getRecordByGroupName(any(), any(), "old_group", any(), any())
        } returns groupPO("old_group", 1)
        every {
            publicVarDao.listVarByGroupName(any(), any(), "old_group", any())
        } returns listOf(
            varPO("old_group", 1, "A", "default_a"),
            varPO("old_group", 1, "B", "default_b"),
            varPO("old_group", 1, "C", "default_c")
        )
        val model = model(
            params = listOf(
                param("A", varGroupName = "old_group"),
                param("B", varGroupName = "old_group"),
                param("C", varGroupName = "old_group"),
                param("OWN", defaultValue = "\${{ variables.A }}-\${variables.C}")
            ),
            refs = listOf(PublicVarGroupRef.create(groupName = "old_group"))
        )

        val preview = service.removeGroup(
            projectId = "project",
            req = VarGroupModelRemoveReq(
                model = model,
                groupName = "old_group",
                resourceType = PublicVarGroupReferenceTypeEnum.PIPELINE,
                resourceId = "p-1",
                preview = true
            )
        ).preview!!

        Assertions.assertEquals(setOf("A", "C"), preview.ownVarNames.toSet())
        Assertions.assertEquals(listOf("B"), preview.droppedVarNames)

        // 非预览模式：返回转换后的模型，params 仅保留被引用变量并移除组引用
        val convertModel = model(
            params = listOf(
                param("A", varGroupName = "old_group"),
                param("B", varGroupName = "old_group"),
                param("C", varGroupName = "old_group"),
                param("OWN", defaultValue = "\${{ variables.A }}-\${variables.C}")
            ),
            refs = listOf(PublicVarGroupRef.create(groupName = "old_group"))
        )
        service.removeGroup(
            projectId = "project",
            req = VarGroupModelRemoveReq(
                model = convertModel,
                groupName = "old_group",
                resourceType = PublicVarGroupReferenceTypeEnum.PIPELINE,
                resourceId = "p-1",
                preview = false
            )
        )
        val convertedParams = convertModel.getTriggerParams()
        Assertions.assertEquals(listOf("A", "C", "OWN"), convertedParams.map { it.id })
        Assertions.assertEquals("default_a", convertedParams[0].defaultValue)
        Assertions.assertEquals("default_c", convertedParams[1].defaultValue)
        Assertions.assertTrue(convertedParams[0].varGroupName == null)
        Assertions.assertTrue(convertedParams[1].varGroupName == null)
        Assertions.assertTrue(convertModel.publicVarGroups.isNullOrEmpty())
    }

    @Test
    fun replaceGroupComputesKeptResetAddedOwnDroppedTest() {
        every {
            publicVarGroupDao.getRecordByGroupName(any(), any(), "old_group", any(), any())
        } returns groupPO("old_group", 1)
        every {
            publicVarGroupDao.getRecordByGroupName(any(), any(), "new_group", any(), any())
        } returns groupPO("new_group", 2)
        every {
            publicVarDao.listVarByGroupName(any(), any(), "old_group", any())
        } returns listOf(
            varPO("old_group", 1, "KEEP", "old_keep"),
            varPO("old_group", 1, "RESET", "old_reset"),
            varPO("old_group", 1, "REF_OWN", "old_ref"),
            varPO("old_group", 1, "DROP", "old_drop")
        )
        every {
            publicVarDao.listVarByGroupName(any(), any(), "new_group", any())
        } returns listOf(
            varPO("new_group", 2, "KEEP", "new_keep"),
            varPO("new_group", 2, "RESET", "new_reset", BuildFormPropertyType.BOOLEAN),
            varPO("new_group", 2, "ADDED", "new_added")
        )
        val model = model(
            params = listOf(
                param("KEEP", varGroupName = "old_group"),
                param("RESET", varGroupName = "old_group"),
                param("REF_OWN", varGroupName = "old_group"),
                param("DROP", varGroupName = "old_group"),
                param("OWN", defaultValue = "\${REF_OWN}")
            ),
            refs = listOf(
                PublicVarGroupRef.create(
                    groupName = "old_group",
                    values = mapOf("KEEP" to "custom_keep", "RESET" to "custom_reset")
                )
            )
        )

        val req = VarGroupModelReplaceReq(
            model = model,
            groupName = "old_group",
            newGroupName = "new_group",
            resourceType = PublicVarGroupReferenceTypeEnum.PIPELINE,
            resourceId = "p-1",
            preview = true
        )
        val preview = service.replaceGroup(projectId = "project", req = req).preview!!

        Assertions.assertTrue(preview.keptOverrideVarNames.contains("KEEP"))
        Assertions.assertTrue(preview.resetVarNames.contains("RESET"))
        Assertions.assertTrue(preview.ownVarNames.contains("REF_OWN"))
        Assertions.assertTrue(preview.droppedVarNames.contains("DROP"))
        Assertions.assertTrue(preview.addedVarNames.contains("ADDED"))
        Assertions.assertFalse(preview.keptOverrideVarNames.contains("RESET"))

        // 非预览模式：验证参数顺序、覆盖值保留、类型重置与组引用替换
        val convertModel = model(
            params = listOf(
                param("KEEP", varGroupName = "old_group"),
                param("RESET", varGroupName = "old_group"),
                param("REF_OWN", varGroupName = "old_group"),
                param("DROP", varGroupName = "old_group"),
                param("OWN", defaultValue = "\${REF_OWN}")
            ),
            refs = listOf(
                PublicVarGroupRef.create(
                    groupName = "old_group",
                    values = mapOf("KEEP" to "custom_keep", "RESET" to "custom_reset")
                )
            )
        )
        service.replaceGroup(
            projectId = "project",
            req = VarGroupModelReplaceReq(
                model = convertModel,
                groupName = "old_group",
                newGroupName = "new_group",
                resourceType = PublicVarGroupReferenceTypeEnum.PIPELINE,
                resourceId = "p-1",
                preview = false
            )
        )
        val convertedParams = convertModel.getTriggerParams()
        Assertions.assertEquals(
            listOf("KEEP", "RESET", "ADDED", "REF_OWN", "OWN"),
            convertedParams.map { it.id }
        )
        Assertions.assertEquals("custom_keep", convertedParams[0].defaultValue)
        Assertions.assertEquals(BuildFormPropertyType.BOOLEAN, convertedParams[1].type)
        Assertions.assertEquals("new_reset", convertedParams[1].defaultValue)
        Assertions.assertEquals("new_added", convertedParams[2].defaultValue)
        Assertions.assertTrue(convertedParams[3].varGroupName == null)
        Assertions.assertEquals("old_ref", convertedParams[3].defaultValue)
        val newRef = convertModel.publicVarGroups!!.single()
        Assertions.assertEquals("new_group", newRef.groupName)
        Assertions.assertEquals(mapOf("KEEP" to "custom_keep"), newRef.values)
    }

    @Test
    fun normalizeReferencedVarNamesTest() {
        val names = normalizeReferencedVarNames(
            listOf(
                "X",
                " variables.Y ",
                "variables.A == '1' && variables.B != '2'",
                "variables.C"
            )
        )
        Assertions.assertEquals(setOf("X", "Y", "A", "B", "C"), names)
    }
}
