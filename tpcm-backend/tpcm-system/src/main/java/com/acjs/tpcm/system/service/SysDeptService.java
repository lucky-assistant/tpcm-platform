package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.audit.AuditContext;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.common.utils.TreeUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.entity.SysDept;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleDept;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.dto.DeptSaveDTO;
import com.acjs.tpcm.system.domain.vo.DeptTreeVO;
import com.acjs.tpcm.system.mapper.SysDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysUserMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 组织部门树维护与下级部门路径检索服务
 */
@Service
public class SysDeptService {

    /** 唯一顶级根部门主键 ID */
    public static final long ROOT_DEPT_ID = 100L;

    private final SysDeptMapper deptMapper;
    private final SysUserMapper userMapper;
    private final SysRoleDeptMapper roleDeptMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final TokenSessionManager tokenSessionManager;

    public SysDeptService(
            SysDeptMapper deptMapper,
            SysUserMapper userMapper,
            SysRoleDeptMapper roleDeptMapper,
            SysRoleMapper roleMapper,
            SysUserRoleMapper userRoleMapper,
            TokenSessionManager tokenSessionManager) {
        this.deptMapper = deptMapper;
        this.userMapper = userMapper;
        this.roleDeptMapper = roleDeptMapper;
        this.roleMapper = roleMapper;
        this.userRoleMapper = userRoleMapper;
        this.tokenSessionManager = tokenSessionManager;
    }

    /**
     * 查询组织部门树（支持按关键字过滤）
     */
    public List<DeptTreeVO> listDeptTree(String keyword, Integer statusFlag) {
        LambdaQueryWrapper<SysDept> wrapper = new LambdaQueryWrapper<>();
        if (statusFlag != null) {
            wrapper.eq(SysDept::getStatusFlag, statusFlag);
        }
        wrapper.orderByAsc(SysDept::getSortOrder).orderByAsc(SysDept::getId);
        List<SysDept> all = deptMapper.selectList(wrapper);

        Map<Long, String> leaderNameMap = resolveLeaderNames(all);
        List<DeptTreeVO> vos = all.stream().map(d -> toTreeVO(d, leaderNameMap)).toList();

        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase();
            return vos.stream()
                    .filter(v -> v.getDeptName() != null && v.getDeptName().toLowerCase().contains(kw))
                    .toList();
        }
        return TreeUtils.buildTree(vos, 0L, DeptTreeVO::getId, DeptTreeVO::getParentId, DeptTreeVO::setChildren);
    }

    /**
     * 查询某部门及其所有下级部门 ID 集合（含停用部门，基于 ancestors 祖籍路径，无递归 SQL）
     */
    public Set<Long> listDeptAndDescendantIds(Long deptId) {
        if (deptId == null) {
            return Collections.emptySet();
        }
        Set<Long> result = new HashSet<>();
        result.add(deptId);

        String targetToken = "," + deptId + ",";
        List<SysDept> all = deptMapper.selectList(new LambdaQueryWrapper<SysDept>()
                .select(SysDept::getId, SysDept::getAncestors));
        for (SysDept d : all) {
            String anc = d.getAncestors();
            if (anc != null && ("," + anc + ",").contains(targetToken)) {
                result.add(d.getId());
            }
        }
        return result;
    }

    /**
     * 按主键查询单个部门实体（供用户归属校验存在性与启用状态）。
     */
    public SysDept findDeptById(Long deptId) {
        if (deptId == null) {
            return null;
        }
        return deptMapper.selectById(deptId);
    }

    /**
     * 批量解析部门 ID -> 部门名称映射（供用户列表/个人档案高效翻译）
     */
    public Map<Long, String> mapDeptNamesByIds(Set<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return deptMapper.selectList(new LambdaQueryWrapper<SysDept>()
                        .in(SysDept::getId, deptIds)
                        .select(SysDept::getId, SysDept::getDeptName))
                .stream()
                .collect(Collectors.toMap(SysDept::getId, SysDept::getDeptName, (a, b) -> a));
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveDept(DeptSaveDTO dto) {
        Long parentId = dto.getParentId() == null ? 0L : dto.getParentId();
        SysDept current = (dto.getId() != null) ? deptMapper.selectById(dto.getId()) : null;
        if (dto.getId() != null && current == null) {
            throw new BizException("目标部门不存在");
        }
        boolean isRootDept = current != null
                && (Long.valueOf(0L).equals(current.getParentId()) || Long.valueOf(ROOT_DEPT_ID).equals(current.getId()));
        if (current == null && parentId == 0L) {
            throw new BizException("系统仅允许存在唯一的顶级根部门，新增部门必须选择上级部门");
        }
        if (current != null) {
            if (isRootDept) {
                if (parentId != 0L) {
                    throw new BizException("顶级根部门不允许调整上级部门");
                }
                if (Integer.valueOf(0).equals(dto.getStatusFlag())) {
                    throw new BizException("顶级根部门不允许停用");
                }
            } else if (parentId == 0L) {
                throw new BizException("不允许将下级部门提升为同级顶级部门");
            }
        }
        // 仅在新增部门或发生跨层级移动（parentId 变化）时校验新上级部门必须在操作者数据范围内；
        // 编辑本管辖顶层部门自身属性（未改变 parentId）时允许放行，避免部门负责人无法修改自己管辖根部门信息
        Long parentIdToValidate = (current == null || !Objects.equals(current.getParentId(), parentId))
                ? parentId
                : null;
        assertDeptMutationAllowed(dto.getId(), parentIdToValidate);

        Integer effectiveStatus = dto.getStatusFlag() != null
                ? dto.getStatusFlag()
                : (current != null ? current.getStatusFlag() : 1);

        String newAncestors = "0";
        if (parentId != 0L) {
            SysDept parent = deptMapper.selectById(parentId);
            if (parent == null) {
                throw new BizException("所选上级部门不存在");
            }
            if (Integer.valueOf(0).equals(parent.getStatusFlag()) && Integer.valueOf(1).equals(effectiveStatus)) {
                throw new BizException("上级部门处于停用状态，不允许在其下新增或启用子部门");
            }
            newAncestors = parent.getAncestors() + "," + parent.getId();
        }

        if (dto.getId() == null) {
            SysDept entity = new SysDept();
            entity.setParentId(parentId);
            entity.setAncestors(newAncestors);
            entity.setDeptName(dto.getDeptName().trim());
            entity.setLeaderUserId(dto.getLeaderUserId());
            entity.setPhoneNumber(StringUtils.trimToNull(dto.getPhoneNumber()));
            entity.setSortOrder(dto.getSortOrder() == null ? 1 : dto.getSortOrder());
            entity.setStatusFlag(effectiveStatus);
            entity.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
            entity.setDeletedId(0L);
            deptMapper.insert(entity);
            // 新增子部门后通知拥有“本部门及以下”数据权限的相关在线用户重登刷新部门范围（新建部门无自定义角色关联）
            kickDeptScopeUsersAfterCommit(Collections.emptySet(), "组织部门结构已变更，请重新登录刷新数据权限范围");
        } else {
            if (current.getId().equals(parentId)) {
                throw new BizException("上级部门不能选择自己");
            }
            Set<Long> descendants = listDeptAndDescendantIds(current.getId());
            if (descendants.contains(parentId)) {
                throw new BizException("上级部门不能选择当前部门的子孙节点");
            }
            if (Integer.valueOf(0).equals(dto.getStatusFlag())) {
                Set<Long> childIds = new HashSet<>(descendants);
                childIds.remove(current.getId());
                if (!childIds.isEmpty()) {
                    long enabledChildren = deptMapper.selectCount(new LambdaQueryWrapper<SysDept>()
                            .in(SysDept::getId, childIds)
                            .eq(SysDept::getStatusFlag, 1));
                    if (enabledChildren > 0) {
                        throw new BizException("该部门下仍存在 " + enabledChildren + " 个启用状态的子部门，请先停用所有子部门");
                    }
                }
            }
            String oldPrefix = current.getAncestors() + "," + current.getId();
            String newPrefix = newAncestors + "," + current.getId();

            current.setParentId(parentId);
            current.setAncestors(newAncestors);
            current.setDeptName(dto.getDeptName().trim());
            current.setLeaderUserId(dto.getLeaderUserId());
            current.setPhoneNumber(StringUtils.trimToNull(dto.getPhoneNumber()));
            current.setSortOrder(dto.getSortOrder());
            current.setStatusFlag(effectiveStatus);
            current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
            deptMapper.updateById(current);

            // 若移动了层级，级联刷新所有子孙部门的 ancestors 路径并通知受影响在线会话重登刷新数据范围
            if (!oldPrefix.equals(newPrefix)) {
                List<SysDept> all = deptMapper.selectList(null);
                for (SysDept child : all) {
                    if (child.getAncestors() != null
                            && (child.getAncestors().equals(oldPrefix)
                                || child.getAncestors().startsWith(oldPrefix + ","))) {
                        child.setAncestors(newPrefix + child.getAncestors().substring(oldPrefix.length()));
                        deptMapper.updateById(child);
                    }
                }
                kickDeptScopeUsersAfterCommit(current.getId(), "组织部门层级已调整，请重新登录刷新数据权限范围");
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDept(Long id) {
        SysDept dept = deptMapper.selectById(id);
        if (dept == null) {
            return;
        }
        if (Long.valueOf(0L).equals(dept.getParentId()) || Long.valueOf(ROOT_DEPT_ID).equals(dept.getId())) {
            throw new BizException("顶级根部门不允许删除，仅支持修改名称与信息");
        }
        assertDeptMutationAllowed(id, null);
        long childCount = deptMapper.selectCount(new LambdaQueryWrapper<SysDept>().eq(SysDept::getParentId, id));
        if (childCount > 0) {
            throw new BizException("该部门下仍存在 " + childCount + " 个子部门，请先移除子部门");
        }
        long userCount = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getDeptId, id));
        if (userCount > 0) {
            throw new BizException("该部门下仍归属有 " + userCount + " 名用户，请先调整用户所属部门");
        }
        Set<Long> customRoleIds = roleDeptMapper.selectList(
                        new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getDeptId, id))
                .stream().map(SysRoleDept::getRoleId).collect(Collectors.toSet());

        AuditContext.setSummary("删除部门「" + dept.getDeptName() + "」（ID=" + id + "）");
        deptMapper.deleteById(id);
        roleDeptMapper.delete(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getDeptId, id));

        kickDeptScopeUsersAfterCommit(customRoleIds, "组织部门结构已调整，请重新登录刷新数据权限范围");
    }

    private void assertDeptMutationAllowed(Long targetDeptId, Long parentId) {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (operator.isSuperAdmin() || operator.isDataScopeAll()) {
            return;
        }
        Set<Long> allowed = operator.getDataScopeDeptIds();
        if (allowed == null || allowed.isEmpty()) {
            throw new BizException("权限不足：当前数据权限不允许维护组织部门");
        }
        if (targetDeptId != null && !allowed.contains(targetDeptId)) {
            throw new BizException("权限不足：无权操作数据权限范围之外的部门");
        }
        if (parentId != null && (parentId == 0L || !allowed.contains(parentId))) {
            throw new BizException("权限不足：上级部门超出您当前的数据权限范围");
        }
    }

    private void kickDeptScopeUsersAfterCommit(Long deptId, String reason) {
        Set<Long> customRoleIds = roleDeptMapper.selectList(
                        new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getDeptId, deptId))
                .stream().map(SysRoleDept::getRoleId).collect(Collectors.toSet());
        kickDeptScopeUsersAfterCommit(customRoleIds, reason);
    }

    private void kickDeptScopeUsersAfterCommit(Set<Long> customRoleIds, String reason) {
        Set<Long> affectedRoleIds = new HashSet<>(customRoleIds);
        roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                        .eq(SysRole::getStatusFlag, 1)
                        .eq(SysRole::getDataScope, DataScopeHelper.SCOPE_DEPT_AND_CHILD)
                        .select(SysRole::getId))
                .forEach(r -> affectedRoleIds.add(r.getId()));
        if (affectedRoleIds.isEmpty()) {
            return;
        }
        List<Long> affectedUserIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getRoleId, affectedRoleIds))
                .stream().map(SysUserRole::getUserId).distinct().toList();
        if (affectedUserIds.isEmpty()) {
            return;
        }
        TransactionUtils.afterCommit(() -> {
            for (Long uid : affectedUserIds) {
                tokenSessionManager.kickUserSessions(uid, reason);
            }
        });
    }

    private Map<Long, String> resolveLeaderNames(List<SysDept> depts) {
        Set<Long> leaderIds = depts.stream()
                .map(SysDept::getLeaderUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (leaderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>();
        userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                        .in(SysUser::getId, leaderIds)
                        .select(SysUser::getId, SysUser::getUserName))
                .forEach(u -> map.put(u.getId(), u.getUserName()));
        return map;
    }

    private DeptTreeVO toTreeVO(SysDept d, Map<Long, String> leaderNameMap) {
        DeptTreeVO vo = new DeptTreeVO();
        vo.setId(d.getId());
        vo.setParentId(d.getParentId());
        vo.setAncestors(d.getAncestors());
        vo.setDeptName(d.getDeptName());
        vo.setLeaderUserId(d.getLeaderUserId());
        vo.setLeaderUserName(d.getLeaderUserId() != null ? leaderNameMap.get(d.getLeaderUserId()) : null);
        vo.setPhoneNumber(d.getPhoneNumber());
        vo.setSortOrder(d.getSortOrder());
        vo.setStatusFlag(d.getStatusFlag());
        vo.setRemarkText(d.getRemarkText());
        vo.setCreateTime(d.getCreateTime());
        return vo;
    }
}
