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

package com.tencent.devops.process.api

import com.tencent.devops.common.api.exception.ErrorCodeException
import com.tencent.devops.common.api.pojo.Page
import com.tencent.devops.common.api.pojo.Result
import com.tencent.devops.common.auth.api.AuthPermission
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.enums.PublicVarGroupReferenceTypeEnum
import com.tencent.devops.common.web.RestResource
import com.tencent.devops.process.api.user.UserPublicVarGroupResource
import com.tencent.devops.process.constant.ProcessMessageCode
import com.tencent.devops.process.permission.PipelinePermissionService
import com.tencent.devops.process.permission.`var`.PublicVarGroupPermissionService
import com.tencent.devops.process.permission.template.PipelineTemplatePermissionService
import com.tencent.devops.process.pojo.`var`.VarGroupModelRemoveReq
import com.tencent.devops.process.pojo.`var`.VarGroupModelReplaceReq
import com.tencent.devops.process.pojo.`var`.VarGroupModelTransformResp
import com.tencent.devops.process.pojo.`var`.`do`.PublicVarGroupDO
import com.tencent.devops.process.pojo.`var`.dto.PublicVarGroupDTO
import com.tencent.devops.process.pojo.`var`.dto.PublicVarGroupInfoQueryReqDTO
import com.tencent.devops.process.pojo.`var`.vo.PublicVarGroupVO
import com.tencent.devops.process.pojo.`var`.vo.PublicVarGroupYamlStringVO
import com.tencent.devops.process.service.`var`.PublicVarGroupModelTransformService
import com.tencent.devops.process.service.`var`.PublicVarGroupService
import jakarta.ws.rs.core.Response
import org.springframework.beans.factory.annotation.Autowired

@RestResource
class UserPublicVarGroupResourceImpl @Autowired constructor(
    private val publicVarGroupService: PublicVarGroupService,
    private val publicVarGroupPermissionService: PublicVarGroupPermissionService,
    private val publicVarGroupModelTransformService: PublicVarGroupModelTransformService,
    private val pipelinePermissionService: PipelinePermissionService,
    private val pipelineTemplatePermissionService: PipelineTemplatePermissionService
) : UserPublicVarGroupResource {

    override fun addGroup(
        userId: String,
        projectId: String,
        publicVarGroup: PublicVarGroupVO
    ): Result<String> {
        // 校验创建权限
        publicVarGroupPermissionService.checkPublicVarGroupCreatePermission(
            userId = userId,
            projectId = projectId
        )
        return Result(
            publicVarGroupService.saveGroup(
                publicVarGroupDTO = PublicVarGroupDTO(
                    projectId = projectId,
                    userId = userId,
                    publicVarGroup = publicVarGroup
                ),
                allowUpgrade = false
            )
        )
    }

    override fun updateGroup(
        userId: String,
        projectId: String,
        publicVarGroup: PublicVarGroupVO
    ): Result<String> {
        // 校验编辑权限
        publicVarGroupPermissionService.checkPublicVarGroupPermissionWithMessage(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.EDIT,
            groupName = publicVarGroup.groupName
        )
        return Result(
            publicVarGroupService.updateGroup(
                PublicVarGroupDTO(
                    projectId = projectId,
                    userId = userId,
                    publicVarGroup = publicVarGroup
                )
            )
        )
    }

    override fun getGroups(
        userId: String,
        projectId: String,
        filterByGroupName: String?,
        filterByGroupDesc: String?,
        filterByUpdater: String?,
        filterByVarName: String?,
        filterByVarAlias: String?,
        page: Int,
        pageSize: Int
    ): Result<Page<PublicVarGroupDO>> {
        // 列表接口不设项目级前置校验：返回全量组 + 资源级 permission 标记，由前端按标记过滤展示
        return Result(publicVarGroupService.getGroups(
            userId = userId,
            queryReq = PublicVarGroupInfoQueryReqDTO(
                projectId = projectId,
                filterByGroupName = filterByGroupName,
                filterByGroupDesc = filterByGroupDesc,
                filterByUpdater = filterByUpdater,
                filterByVarName = filterByVarName,
                filterByVarAlias = filterByVarAlias,
                page = page,
                pageSize = pageSize
            )
        ))
    }

    override fun getGroupNames(userId: String, projectId: String): Result<List<String>> {
        // 校验列表权限
        publicVarGroupPermissionService.checkPublicVarGroupPermissions(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.LIST
        )
        return Result(publicVarGroupService.listGroupNames(projectId))
    }

    override fun importGroup(
        userId: String,
        projectId: String,
        yaml: PublicVarGroupYamlStringVO
    ): Result<String> {
        // 校验创建权限
        publicVarGroupPermissionService.checkPublicVarGroupCreatePermission(
            userId = userId,
            projectId = projectId
        )
        return Result(publicVarGroupService.importGroup(
            userId = userId,
            projectId = projectId,
            yaml = yaml
        ))
    }

    override fun exportGroup(
        userId: String,
        projectId: String,
        groupName: String,
        version: Int?
    ): Response {
        // 校验查看权限
        publicVarGroupPermissionService.checkPublicVarGroupPermissionWithMessage(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.VIEW,
            groupName = groupName
        )
        return publicVarGroupService.exportGroup(
            projectId = projectId,
            groupName = groupName,
            version = version
        )
    }

    override fun deleteGroup(userId: String, projectId: String, groupName: String): Result<Boolean> {
        // 校验删除权限
        publicVarGroupPermissionService.checkPublicVarGroupPermissionWithMessage(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.DELETE,
            groupName = groupName
        )
        return Result(publicVarGroupService.deleteGroup(
            userId = userId,
            projectId = projectId,
            groupName = groupName
        ))
    }

    override fun convertGroupYaml(userId: String, projectId: String, publicVarGroup: PublicVarGroupVO): Result<String> {
        // 纯格式转换不读库，groupName 可能是未创建的新组，用项目级 VIEW 校验
        publicVarGroupPermissionService.checkPublicVarGroupPermissions(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.VIEW
        )
        return Result(publicVarGroupService.convertGroupYaml(
            userId = userId,
            projectId = projectId,
            publicVarGroup = publicVarGroup
        ))
    }

    override fun convertYamlToGroup(
        userId: String,
        projectId: String,
        yaml: PublicVarGroupYamlStringVO
    ): Result<PublicVarGroupVO> {
        // 校验查看权限
        publicVarGroupPermissionService.checkPublicVarGroupPermissions(
            userId = userId,
            projectId = projectId,
            permission = AuthPermission.VIEW
        )
        return Result(publicVarGroupService.convertYamlToGroup(
            userId = userId,
            projectId = projectId,
            yaml = yaml
        ))
    }

    override fun removeVarGroupFromModel(
        userId: String,
        projectId: String,
        request: VarGroupModelRemoveReq
    ): Result<VarGroupModelTransformResp> {
        val (resourceType, resourceId) = resolveResourceContext(
            model = request.model,
            requestedType = request.resourceType,
            requestedId = request.resourceId
        )
        checkModelTransformPermission(
            userId = userId,
            projectId = projectId,
            resourceType = resourceType,
            resourceId = resourceId
        )
        return Result(publicVarGroupModelTransformService.removeGroup(
            projectId = projectId,
            req = request
        ))
    }

    override fun replaceVarGroupInModel(
        userId: String,
        projectId: String,
        request: VarGroupModelReplaceReq
    ): Result<VarGroupModelTransformResp> {
        val (resourceType, resourceId) = resolveResourceContext(
            model = request.model,
            requestedType = request.resourceType,
            requestedId = request.resourceId
        )
        checkModelTransformPermission(
            userId = userId,
            projectId = projectId,
            resourceType = resourceType,
            resourceId = resourceId
        )
        return Result(publicVarGroupModelTransformService.replaceGroup(
            projectId = projectId,
            req = request
        ))
    }

    private fun resolveResourceContext(
        model: Model,
        requestedType: PublicVarGroupReferenceTypeEnum,
        requestedId: String?
    ): Pair<PublicVarGroupReferenceTypeEnum, String?> {
        val resourceType = when {
            !model.pipelineId.isNullOrBlank() -> PublicVarGroupReferenceTypeEnum.PIPELINE
            !model.templateId.isNullOrBlank() -> PublicVarGroupReferenceTypeEnum.TEMPLATE
            else -> requestedType
        }
        val resourceId = requestedId?.takeIf { it.isNotBlank() } ?: when (resourceType) {
            PublicVarGroupReferenceTypeEnum.TEMPLATE -> model.templateId
            PublicVarGroupReferenceTypeEnum.PIPELINE -> model.pipelineId
        }
        return resourceType to resourceId
    }

    /**
     * 模型转换接口的权限校验：模板需模板编辑权限，流水线需流水线编辑权限（新建时需创建权限）。
     */
    private fun checkModelTransformPermission(
        userId: String,
        projectId: String,
        resourceType: PublicVarGroupReferenceTypeEnum,
        resourceId: String?
    ) {
        when (resourceType) {
            PublicVarGroupReferenceTypeEnum.TEMPLATE -> {
                pipelineTemplatePermissionService.checkPipelineTemplatePermissionWithMessage(
                    userId = userId,
                    projectId = projectId,
                    permission = AuthPermission.EDIT,
                    templateId = resourceId?.takeIf { it.isNotBlank() }
                )
            }
            PublicVarGroupReferenceTypeEnum.PIPELINE -> {
                if (resourceId.isNullOrBlank()) {
                    val hasCreatePermission = pipelinePermissionService.checkPipelinePermission(
                        userId = userId,
                        projectId = projectId,
                        permission = AuthPermission.CREATE
                    )
                    if (!hasCreatePermission) {
                        throw ErrorCodeException(
                            errorCode = ProcessMessageCode.USER_NEED_PROJECT_X_PERMISSION,
                            params = arrayOf(userId, projectId)
                        )
                    }
                } else {
                    pipelinePermissionService.validPipelinePermission(
                        userId = userId,
                        projectId = projectId,
                        pipelineId = resourceId,
                        permission = AuthPermission.EDIT,
                        message = null
                    )
                }
            }
        }
    }
}
