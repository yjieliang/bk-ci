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

import com.tencent.devops.common.api.constant.CommonMessageCode
import com.tencent.devops.common.api.exception.ErrorCodeException
import com.tencent.devops.common.api.util.JsonUtil
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.ModelPublicVarExpansion
import com.tencent.devops.common.pipeline.enums.PipelineInstanceTypeEnum
import com.tencent.devops.common.pipeline.enums.PublicVarGroupReferenceTypeEnum
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.common.pipeline.utils.ModelVarRefUtils
import com.tencent.devops.common.pipeline.utils.PublicVarOverrideUtils
import com.tencent.devops.process.constant.ProcessMessageCode
import com.tencent.devops.process.dao.`var`.PublicVarDao
import com.tencent.devops.process.dao.`var`.PublicVarGroupDao
import com.tencent.devops.process.engine.dao.PipelineResourceDao
import com.tencent.devops.process.engine.dao.PipelineResourceVersionDao
import com.tencent.devops.process.engine.dao.template.TemplatePipelineDao
import com.tencent.devops.process.pojo.`var`.VarGroupModelRemoveReq
import com.tencent.devops.process.pojo.`var`.VarGroupModelReplaceReq
import com.tencent.devops.process.pojo.`var`.VarGroupModelTransformResp
import com.tencent.devops.process.pojo.`var`.vo.VarGroupTransformPreviewVO
import com.tencent.devops.process.utils.KEY_PIPELINE_ID
import org.jooq.DSLContext
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

/**
 * 基于当前编辑中的草稿 Model 完成公共变量组的移除/更换（方案 A：纯计算，不落库）。
 * 前端拿到转换后的 Model 后继续走原有保存/发布接口。
 *
 * 规则见需求 #13890：
 * - 移除：只保留编排引用到的变量，成为本流水线/本模板自有变量，定义整份保留；其余丢弃；变量组引用删除。
 * - 更换：从当前变量组展开，不经过添加变量组；按同名变量的类型与单独保存状态决定取值；新组没有且被编排引用的转为自有变量。
 * - 约束流水线/约束实例（model.template != null）不允许移除/更换。
 */
@Service
@Suppress("LongParameterList")
class PublicVarGroupModelTransformService @Autowired constructor(
    private val dslContext: DSLContext,
    private val publicVarGroupDao: PublicVarGroupDao,
    private val publicVarDao: PublicVarDao,
    private val templatePipelineDao: TemplatePipelineDao,
    private val pipelineResourceVersionDao: PipelineResourceVersionDao,
    private val pipelineResourceDao: PipelineResourceDao
) {

    /**
     * 移除变量组。
     */
    fun removeGroup(projectId: String, req: VarGroupModelRemoveReq): VarGroupModelTransformResp {
        val model = req.model
        assertNotConstrained(model)
        val resourceType = resolveResourceType(model, req.resourceType)
        validateTransformRequest(
            projectId = projectId,
            model = model,
            resourceType = resourceType,
            resourceId = req.resourceId
        )
        requireNotBlank(req.groupName, "groupName")
        model.handlePublicVarInfo()
        val refs = model.publicVarGroups.orEmpty()
        val ref = refs.firstOrNull { it.groupName == req.groupName } ?: throw ErrorCodeException(
            errorCode = ProcessMessageCode.ERROR_PIPELINE_COMMON_VAR_GROUP_NOT_EXIST,
            params = arrayOf(req.groupName)
        )
        val groupVars = loadGroupVars(projectId = projectId, ref = ref)
        val effectiveResourceId = req.resourceId?.takeIf { it.isNotBlank() } ?: when (resourceType) {
            PublicVarGroupReferenceTypeEnum.TEMPLATE -> model.templateId
            PublicVarGroupReferenceTypeEnum.PIPELINE -> model.pipelineId
        }
        val referencedNames = referencedVarNames(
            projectId = projectId,
            model = model,
            resourceType = resourceType,
            resourceId = effectiveResourceId
        )
        val keptVars = groupVars.filter { it.id in referencedNames }.map { it.toOwnVariable() }
        val droppedVarNames = groupVars.filter { it.id !in referencedNames }.map { it.id }
        val (hasConstraintInstance, hasInstanceSavedDefault) = resolveTemplateConstraintMarks(
            projectId = projectId,
            resourceType = resourceType,
            templateId = effectiveResourceId ?: model.templateId,
            groupName = req.groupName,
            removedVarNames = groupVars.map { it.id }.toSet()
        )
        val preview = VarGroupTransformPreviewVO(
            ownVarNames = keptVars.map { it.id },
            droppedVarNames = droppedVarNames,
            hasConstraintInstance = hasConstraintInstance,
            hasInstanceSavedDefault = hasInstanceSavedDefault
        )
        if (req.preview) {
            return VarGroupModelTransformResp(preview = preview)
        }
        applyRemovedGroup(model = model, groupName = req.groupName, keptVars = keptVars)
        return VarGroupModelTransformResp(model = model, preview = preview)
    }

    /**
     * 更换变量组。
     */
    @Suppress("LongMethod", "ComplexMethod")
    fun replaceGroup(projectId: String, req: VarGroupModelReplaceReq): VarGroupModelTransformResp {
        val model = req.model
        assertNotConstrained(model)
        val resourceType = resolveResourceType(model, req.resourceType)
        validateTransformRequest(
            projectId = projectId,
            model = model,
            resourceType = resourceType,
            resourceId = req.resourceId
        )
        requireNotBlank(req.groupName, "groupName")
        requireNotBlank(req.newGroupName, "newGroupName")
        model.handlePublicVarInfo()
        val refs = model.publicVarGroups.orEmpty()
        val oldIndex = refs.indexOfFirst { it.groupName == req.groupName }
        if (oldIndex < 0) {
            throw ErrorCodeException(
                errorCode = ProcessMessageCode.ERROR_PIPELINE_COMMON_VAR_GROUP_NOT_EXIST,
                params = arrayOf(req.groupName)
            )
        }
        if (req.newGroupName == req.groupName) {
            throw ErrorCodeException(
                errorCode = CommonMessageCode.ERROR_INVALID_PARAM_,
                params = arrayOf("newGroupName cannot equal groupName")
            )
        }
        if (refs.any { it.groupName == req.newGroupName }) {
            throw ErrorCodeException(
                errorCode = CommonMessageCode.ERROR_INVALID_PARAM_,
                params = arrayOf("target variable group is already referenced: ${req.newGroupName}")
            )
        }
        val oldRef = refs[oldIndex]
        val oldGroupVars = loadGroupVars(projectId = projectId, ref = oldRef)
        val newRefTemplate = PublicVarGroupRef.create(
            groupName = req.newGroupName,
            version = req.newGroupVersion,
            versionName = req.newGroupVersionName
        )
        val newGroupVars = loadGroupVars(projectId = projectId, ref = newRefTemplate)
        val newGroupVersion = newRefTemplate.version

        // 冲突校验：目标组变量与本流水线/本模板自有变量、其它引用变量组
        val otherRefs = refs.filterIndexed { index, _ -> index != oldIndex }
        validateReplaceConflicts(
            model = model,
            projectId = projectId,
            resourceType = resourceType,
            newGroupName = req.newGroupName,
            newGroupVarNames = newGroupVars.map { it.id },
            otherRefs = otherRefs
        )

        val oldVarsById = oldGroupVars.associateBy { it.id }
        val newVarIds = newGroupVars.map { it.id }.toSet()
        val oldValues = oldRef.values.orEmpty()
        val newValues = LinkedHashMap<String, Any?>()
        val newGroupParams = mutableListOf<BuildFormProperty>()
        val ownConvertedVars = mutableListOf<BuildFormProperty>()
        val addedVarNames = mutableListOf<String>()
        val keptOverrideVarNames = mutableListOf<String>()
        val resetVarNames = mutableListOf<String>()
        val ownVarNames = mutableListOf<String>()
        val droppedVarNames = mutableListOf<String>()

        // 1. 目标组变量（按新组定义顺序）：同名按类型/单独保存状态决定取值
        newGroupVars.forEach { newVar ->
            val oldVar = oldVarsById[newVar.id]
            if (oldVar == null) {
                addedVarNames.add(newVar.id)
            }
            val newProp = newVar.copy(
                varGroupName = req.newGroupName,
                varGroupVersion = newGroupVersion,
                removeFlag = false
            )
            if (oldVar != null && oldValues.containsKey(oldVar.id) && oldValues[oldVar.id] != null) {
                when {
                    oldVar.type != newVar.type -> {
                        resetVarNames.add(oldVar.id)
                    }
                    !PublicVarOverrideUtils.isInputVariable(newProp) -> {
                        resetVarNames.add(oldVar.id)
                    }
                    else -> {
                        val keptValue = oldValues[oldVar.id]
                        val applied = PublicVarOverrideUtils.applyOverrideValue(newProp, keptValue)
                        if (applied) {
                            newValues[oldVar.id] = keptValue
                            keptOverrideVarNames.add(oldVar.id)
                        } else {
                            resetVarNames.add(oldVar.id)
                        }
                    }
                }
            }
            newGroupParams.add(newProp)
        }

        // 2. 旧组中不在新组的变量：编排引用则成为自有变量（定义整份保留），否则丢弃
        val referencedNames = referencedVarNames(
            projectId = projectId,
            model = model,
            resourceType = resourceType,
            resourceId = req.resourceId?.takeIf { it.isNotBlank() } ?: when (resourceType) {
                PublicVarGroupReferenceTypeEnum.TEMPLATE -> model.templateId
                PublicVarGroupReferenceTypeEnum.PIPELINE -> model.pipelineId
            }
        )
        oldGroupVars.forEach { oldVar ->
            if (oldVar.id in newVarIds) return@forEach
            if (oldVar.id in referencedNames) {
                ownConvertedVars.add(oldVar.toOwnVariable())
                ownVarNames.add(oldVar.id)
            } else {
                droppedVarNames.add(oldVar.id)
            }
        }

        val preview = VarGroupTransformPreviewVO(
            ownVarNames = ownVarNames,
            droppedVarNames = droppedVarNames,
            addedVarNames = addedVarNames,
            keptOverrideVarNames = keptOverrideVarNames,
            resetVarNames = resetVarNames
        )
        if (req.preview) {
            return VarGroupModelTransformResp(preview = preview)
        }

        // 3. 替换 params：移除旧组成员，在旧组原位置写入新组成员 + 转为自有的变量
        val params = model.getTriggerParams()
        var insertIndex = params.indexOfFirst { it.varGroupName == req.groupName }
        if (insertIndex < 0) insertIndex = params.size
        val remaining = params.filterNot { it.varGroupName == req.groupName }.toMutableList()
        val insertList = newGroupParams + ownConvertedVars
        remaining.addAll(insertIndex.coerceAtMost(remaining.size), insertList)
        params.clear()
        params.addAll(remaining)

        // 4. 替换变量组引用（保留位置），写入保留下来的单独保存值
        val newRef = PublicVarGroupRef.create(
            groupName = req.newGroupName,
            version = req.newGroupVersion,
            versionName = req.newGroupVersionName,
            values = newValues
        )
        val newRefs = refs.toMutableList()
        newRefs[oldIndex] = newRef
        model.publicVarGroups = newRefs
        return VarGroupModelTransformResp(model = model, preview = preview)
    }

    /**
     * 模板移除变量组时，计算是否需要在确认弹窗中提示约束实例影响：
     * - hasConstraintInstance：模板存在未删除的约束实例；
     * - hasInstanceSavedDefault：任一约束实例为即将移除变量组中的变量单独保存过默认值（升级后将不再保留）。
     */
    private fun resolveTemplateConstraintMarks(
        projectId: String,
        resourceType: PublicVarGroupReferenceTypeEnum,
        templateId: String?,
        groupName: String,
        removedVarNames: Set<String>
    ): Pair<Boolean, Boolean> {
        if (resourceType != PublicVarGroupReferenceTypeEnum.TEMPLATE || templateId.isNullOrBlank()) {
            return false to false
        }
        val instancePipelineIds = templatePipelineDao.listPipeline(
            dslContext = dslContext,
            projectId = projectId,
            instanceType = PipelineInstanceTypeEnum.CONSTRAINT.type,
            templateIds = listOf(templateId),
            deleteFlag = false
        ).map { it[KEY_PIPELINE_ID] as String }
        if (instancePipelineIds.isEmpty()) {
            return false to false
        }
        // 覆盖键还包括变量组历史版本中被删除的变量，升级时同样会被丢弃
        val allRemovedVarNames = removedVarNames +
            publicVarDao.listAllVarNamesByGroupName(dslContext, projectId, groupName)
        val hasSavedDefault = anyInstanceHasSavedOverride(
            projectId = projectId,
            pipelineIds = instancePipelineIds,
            groupVarNames = allRemovedVarNames
        )
        return true to hasSavedDefault
    }

    /**
     * 批量查询约束实例模型（先草稿、后正式版本），命中任一实例单独保存默认值后即提前结束解析。
     */
    private fun anyInstanceHasSavedOverride(
        projectId: String,
        pipelineIds: List<String>,
        groupVarNames: Set<String>
    ): Boolean {
        if (pipelineIds.isEmpty() || groupVarNames.isEmpty()) return false
        val draftModels = pipelineResourceVersionDao.listDraftModelStringsByPipelineIds(
            dslContext = dslContext,
            projectId = projectId,
            pipelineIds = pipelineIds
        )
        // 同时检查草稿与正式版本，避免草稿存在但未保存默认值、正式版本已有默认值等场景漏提示
        val releaseModels = pipelineResourceDao.listLatestModelResource(
            dslContext = dslContext,
            pipelineIds = pipelineIds.toSet(),
            projectId = projectId
        )?.associate { it.value1() to it.value3() }.orEmpty()
        val draftHit = pipelineIds.asSequence()
            .mapNotNull { draftModels[it] }
            .any { modelHasOverride(it, groupVarNames) }
        if (draftHit) return true
        // 正式版本与草稿内容相同的跳过重复解析
        return pipelineIds.asSequence()
            .mapNotNull { pipelineId ->
                val releaseModel = releaseModels[pipelineId] ?: return@mapNotNull null
                if (releaseModel == draftModels[pipelineId]) null else releaseModel
            }
            .any { modelHasOverride(it, groupVarNames) }
    }

    private fun modelHasOverride(modelString: String, groupVarNames: Set<String>): Boolean {
        return ModelPublicVarExpansion.withoutExpansion {
            JsonUtil.to(modelString, Model::class.java).template?.templateVariables
                ?.any { it.value != null && it.key in groupVarNames } == true
        }
    }

    private fun resolveResourceType(
        model: Model,
        requestedType: PublicVarGroupReferenceTypeEnum
    ): PublicVarGroupReferenceTypeEnum {
        return when {
            !model.pipelineId.isNullOrBlank() -> PublicVarGroupReferenceTypeEnum.PIPELINE
            !model.templateId.isNullOrBlank() -> PublicVarGroupReferenceTypeEnum.TEMPLATE
            else -> requestedType
        }
    }

    private fun validateTransformRequest(
        projectId: String,
        model: Model,
        resourceType: PublicVarGroupReferenceTypeEnum,
        resourceId: String?
    ) {
        if (!model.projectId.isNullOrBlank() && model.projectId != projectId) {
            throw ErrorCodeException(
                errorCode = CommonMessageCode.ERROR_INVALID_PARAM_,
                params = arrayOf("projectId mismatch with model")
            )
        }
        val modelResourceId = when (resourceType) {
            PublicVarGroupReferenceTypeEnum.TEMPLATE -> model.templateId
            PublicVarGroupReferenceTypeEnum.PIPELINE -> model.pipelineId
        }
        if (!resourceId.isNullOrBlank() && !modelResourceId.isNullOrBlank() && resourceId != modelResourceId) {
            throw ErrorCodeException(
                errorCode = CommonMessageCode.ERROR_INVALID_PARAM_,
                params = arrayOf("resourceId mismatch with model")
            )
        }
    }

    private fun requireNotBlank(value: String, fieldName: String) {
        if (value.isBlank()) {
            throw ErrorCodeException(
                errorCode = CommonMessageCode.ERROR_INVALID_PARAM_,
                params = arrayOf("$fieldName cannot be blank")
            )
        }
    }

    private fun assertNotConstrained(model: Model) {
        if (model.template != null) {
            throw ErrorCodeException(
                errorCode = ProcessMessageCode.ERROR_PUBLIC_VAR_GROUP_TRANSFORM_CONSTRAINT_INSTANCE
            )
        }
    }

    /**
     * 加载变量组定义（固定版本按 pin 的版本，动态版本取最新），并应用引用上单独保存的入参默认值。
     */
    private fun loadGroupVars(projectId: String, ref: PublicVarGroupRef): List<BuildFormProperty> {
        val record = publicVarGroupDao.getRecordByGroupName(
            dslContext = dslContext,
            projectId = projectId,
            groupName = ref.groupName,
            version = ref.version,
            versionName = ref.versionName
        ) ?: throw ErrorCodeException(
            errorCode = ProcessMessageCode.ERROR_PIPELINE_COMMON_VAR_GROUP_NOT_EXIST,
            params = arrayOf(ref.groupName)
        )
        val vars = publicVarDao.listVarByGroupName(
            dslContext = dslContext,
            projectId = projectId,
            groupName = ref.groupName,
            version = record.version
        ).map { JsonUtil.to(it.buildFormProperty, BuildFormProperty::class.java) }
        vars.forEach { PublicVarOverrideUtils.applyOverride(it, ref.values) }
        return vars
    }

    /**
     * 编排引用到的变量名：仅认 ${} 与 ${{}} 表达式，复用 ModelVarRefUtils 同步解析当前 Model。
     */
    private fun referencedVarNames(
        projectId: String,
        model: Model,
        resourceType: PublicVarGroupReferenceTypeEnum,
        resourceId: String?
    ): Set<String> {
        val rawNames = ModelVarRefUtils.parseModelVarReferences(
            model = model,
            projectId = projectId,
            resourceId = resourceId ?: model.pipelineId ?: model.templateId ?: "",
            resourceType = resourceType.name,
            filterByTriggerParams = false
        ).map { it.varName }
        return normalizeReferencedVarNames(rawNames)
    }

    private fun BuildFormProperty.toOwnVariable(): BuildFormProperty {
        return copy(
            varGroupName = null,
            varGroupVersion = null,
            removeFlag = false
        )
    }

    private fun applyRemovedGroup(model: Model, groupName: String, keptVars: List<BuildFormProperty>) {
        val params = model.getTriggerParams()
        val keptMap = keptVars.associateBy { it.id }
        val inserted = mutableSetOf<String>()
        val newParams = mutableListOf<BuildFormProperty>()
        params.forEach { param ->
            if (param.varGroupName == groupName) {
                val kept = keptMap[param.id]
                if (kept != null && inserted.add(param.id)) {
                    newParams.add(kept)
                }
            } else {
                newParams.add(param)
            }
        }
        // 编排引用到但 params 中原本缺失的成员补到末尾
        keptVars.forEach { kept ->
            if (inserted.add(kept.id)) {
                newParams.add(kept)
            }
        }
        params.clear()
        params.addAll(newParams)
        model.publicVarGroups = model.publicVarGroups.orEmpty().filter { it.groupName != groupName }
    }

    /**
     * 更换变量组的冲突校验：
     * - 目标组变量与本流水线/本模板自有变量重名；
     * - 目标组变量与其它引用变量组的变量重名（正在更换的这一组不算重名）。
     */
    private fun validateReplaceConflicts(
        model: Model,
        projectId: String,
        resourceType: PublicVarGroupReferenceTypeEnum,
        newGroupName: String,
        newGroupVarNames: List<String>,
        otherRefs: List<PublicVarGroupRef>
    ) {
        if (newGroupVarNames.isEmpty()) return
        val scopeWord = if (resourceType == PublicVarGroupReferenceTypeEnum.TEMPLATE) "本模板" else "本流水线"
        val ownVarNames = model.getTriggerParams()
            .filter { it.varGroupName.isNullOrBlank() }
            .map { it.id }
            .toSet()
        val conflictOwnVarNames = newGroupVarNames.filter { it in ownVarNames }
        if (conflictOwnVarNames.isNotEmpty()) {
            val pronoun = if (conflictOwnVarNames.size > 1) "这些变量" else "该变量"
            throw ErrorCodeException(
                errorCode = ProcessMessageCode.ERROR_PUBLIC_VAR_GROUP_REPLACE_CONFLICT_OWN_VAR,
                params = arrayOf(conflictOwnVarNames.joinToString("、"), scopeWord, pronoun)
            )
        }
        otherRefs.forEach { otherRef ->
            val otherVarNames = loadGroupVars(projectId = projectId, ref = otherRef)
                .map { it.id }
                .toSet()
            val conflictVarNames = newGroupVarNames.filter { it in otherVarNames }
            if (conflictVarNames.isNotEmpty()) {
                throw ErrorCodeException(
                    errorCode = ProcessMessageCode.ERROR_PUBLIC_VAR_GROUP_REPLACE_CONFLICT_GROUP_VAR,
                    params = arrayOf(conflictVarNames.joinToString("、"), otherRef.groupName)
                )
            }
        }
    }
}

private val VAR_REF_IDENTIFIER_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
private val VAR_REF_VARIABLES_TOKEN_REGEX = Regex("""variables\.([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.IGNORE_CASE)
private const val VAR_REF_VARIABLES_PREFIX = "variables."

/**
 * 规范化表达式提取出的变量名：
 * - 去掉首尾空格及 `variables.` 前缀；
 * - 简单变量名直接返回；
 * - 条件表达式等复杂内容中提取所有 `variables.XXX` 变量名。
 */
internal fun normalizeReferencedVarNames(rawNames: Iterable<String>): Set<String> {
    val result = mutableSetOf<String>()
    rawNames.forEach { raw ->
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@forEach
        val normalized = if (trimmed.startsWith(VAR_REF_VARIABLES_PREFIX, ignoreCase = true)) {
            trimmed.substring(VAR_REF_VARIABLES_PREFIX.length).trim()
        } else {
            trimmed
        }
        if (VAR_REF_IDENTIFIER_REGEX.matches(normalized)) {
            result.add(normalized)
        } else {
            VAR_REF_VARIABLES_TOKEN_REGEX.findAll(trimmed).forEach { match ->
                result.add(match.groupValues[1])
            }
        }
    }
    return result
}
