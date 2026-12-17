package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.TreeUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.RoleGrantPermDTO;
import com.acjs.tpcm.system.domain.dto.RoleSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleDept;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.vo.PermTreeVO;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * RBAC 角色管理、三级菜单权限树授权与行级数据权限聚合服务
 * <p>
 * 强制执行 Fail-Closed 权限上限约束：非超管操作者只能管理与分配功能权限和数据权限均不超过自身上限的角色；
 * 角色状态、数据范围或菜单授权变更后，均在事务提交后踢出该角色下的在线会话。
 * </p>
 */
@Service
public class SysRolePermService {

    private final SysRoleMapper roleMapper;
    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysRoleDeptMapper roleDeptMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysDeptService deptService;
    private final TokenSessionManager tokenSessionManager;

    public SysRolePermService(
            SysRoleMapper roleMapper,
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysRoleDeptMapper roleDeptMapper,
            SysUserRoleMapper userRoleMapper,
            SysDeptService deptService,
            TokenSessionManager tokenSessionManager) {
        this.roleMapper = roleMapper;
        this.menuMapper = menuMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.roleDeptMapper = roleDeptMapper;
        this.userRoleMapper = userRoleMapper;
        this.deptService = deptService;
        this.tokenSessionManager = tokenSessionManager;
    }

    /**
     * 查询角色列表（非超管自动隐藏超级管理员角色，按排序号与 ID 升序）。
     */
    public List<SysRole> listAllRoles() {
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<SysRole>()
                .orderByAsc(SysRole::getSortOrder)
                .orderByAsc(SysRole::getId);
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator != null && !operator.isSuperAdmin()) {
            wrapper.ne(SysRole::getRoleCode, LoginUser.SUPER_ADMIN_ROLE);
        }
        return roleMapper.selectList(wrapper);
    }

    /**
     * 查询启用状态的角色列表（用于用户分配角色下拉框；仅内置 admin 可见 super_admin）。
     */
    public List<SysRole> listEnabledRoles() {
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getStatusFlag, 1)
                .orderByAsc(SysRole::getSortOrder);
        LoginUser operator = SecurityContextUtils.getLoginUser();
        // 仅系统内置 admin 在用户分配角色下拉框中可见 super_admin，防止常规超管无限裂变新超管
        if (operator != null && !"admin".equalsIgnoreCase(operator.getUserAccount())) {
            wrapper.ne(SysRole::getRoleCode, LoginUser.SUPER_ADMIN_ROLE);
        }
        return roleMapper.selectList(wrapper);
    }

    /**
     * 查询指定角色绑定的自定义数据权限部门 ID 列表。
     */
    public List<Long> listDeptIdsByRoleId(Long roleId) {
        return roleDeptMapper.selectList(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getRoleId, roleId))
                .stream()
                .map(SysRoleDept::getDeptId)
                .toList();
    }

    /**
     * 查询指定用户当前绑定的有效（启用态）角色中文名称列表（供工作台与个人中心展示）。
     */
    public List<String> listActiveRoleNamesByUserId(Long userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        Set<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRole>()
                        .eq(SysUserRole::getUserId, userId)
                        .select(SysUserRole::getRoleId))
                .stream()
                .map(SysUserRole::getRoleId)
                .collect(Collectors.toSet());
        if (roleIds.isEmpty()) {
            return Collections.emptyList();
        }
        return roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                        .in(SysRole::getId, roleIds)
                        .eq(SysRole::getStatusFlag, 1)
                        .orderByAsc(SysRole::getSortOrder)
                        .orderByAsc(SysRole::getId))
                .stream()
                .map(SysRole::getRoleName)
                .filter(name -> name != null && !name.isBlank())
                .toList();
    }

    /**
     * 新增或更新角色基础信息与数据权限范围。
     * <p>
     * 业务与安全规则：
     * 1. 未删除角色内 {@code role_code}（小写）与 {@code role_name}（忽略大小写）均不可重复；
     * 2. 内置角色禁止修改编码；超级管理员角色禁止修改编码、停用或缩小数据权限范围；
     * 3. 副作用：角色状态、编码或数据范围变更时，在事务提交后踢出绑定该角色的在线用户。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveRole(RoleSaveDTO dto) {
        // 一、参数归一化与权限上限校验
        String code = dto.getRoleCode().trim().toLowerCase(Locale.ROOT);
        String roleName = dto.getRoleName().trim();
        int dataScope = validateDataScope(dto.getDataScope());
        Set<Long> customDeptIds = resolveAndValidateCustomDepts(dataScope, dto.getDeptIds());

        LoginUser operator = requireOperator();
        assertRoleDataScopeAssignable(dataScope, customDeptIds, operator);

        SysRole existingByCode = findByRoleCode(code);
        assertRoleNameUnique(roleName, dto.getId());

        // 二、核心写入（新增 / 更新分离）
        SaveRoleOutcome outcome = (dto.getId() == null)
                ? createRole(dto, code, roleName, dataScope, existingByCode)
                : updateRole(dto, code, roleName, dataScope, existingByCode, operator);

        // 三、维护自定义数据权限部门与提交后副作用
        replaceRoleDepts(outcome.roleId(), outcome.effectiveDataScope(), customDeptIds);
        if (outcome.kickReason() != null) {
            kickUsersOfRoleAfterCommit(outcome.roleId(), outcome.kickReason());
        }
    }

    /**
     * 逻辑删除自定义角色并清理其菜单与自定义部门关联。
     * <p>
     * 约束：系统内置角色（{@code builtinFlag=1} 或 {@code super_admin}）禁止删除；仍绑定用户的角色禁止删除。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long roleId) {
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) {
            return;
        }
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode())
                || (role.getBuiltinFlag() != null && role.getBuiltinFlag() == 1)) {
            throw new BizException("系统内置角色 [" + role.getRoleName() + "] 不允许删除");
        }
        assertRoleWithinOperatorAuthority(role, requireOperator());
        long boundUsers = userRoleMapper.selectCount(
                new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getRoleId, roleId));
        if (boundUsers > 0) {
            throw new BizException("该角色下仍绑定有 " + boundUsers + " 名用户，请先解除绑定后再删除");
        }

        roleMapper.deleteById(roleId);
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, roleId));
        roleDeptMapper.delete(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getRoleId, roleId));
    }

    /**
     * 查询当前操作者可见的三级菜单权限树（供角色授权页勾选；非超管仅展示自身已拥有的权限子树）。
     */
    public List<PermTreeVO> listFullPermTree() {
        List<SysMenu> all = filterWithEnabledAncestors(menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .eq(SysMenu::getStatusFlag, 1)
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId)));

        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator != null && !operator.isSuperAdmin()) {
            if (operator.isOnlySecAdmin()) {
                // 安全保密管理员可为自定义角色分配除安全审计中心外的常规系统/业务权限
                all = all.stream().filter(m -> !isAuditOnlyMenu(m)).toList();
            } else {
                Set<Long> ownMenuIds = loadOperatorGrantedMenuIds(operator.getUserId());
                Map<Long, SysMenu> menuById = all.stream()
                        .collect(Collectors.toMap(SysMenu::getId, m -> m, (a, b) -> a));
                Set<Long> visibleIds = new HashSet<>(ownMenuIds);
                // 补齐已拥有权限节点的祖先目录/菜单，保证树形展示不断链
                for (Long id : ownMenuIds) {
                    SysMenu cur = menuById.get(id);
                    int guard = 0;
                    while (cur != null && cur.getParentId() != null && cur.getParentId() != 0L && guard++ < 32) {
                        visibleIds.add(cur.getParentId());
                        cur = menuById.get(cur.getParentId());
                    }
                }
                all = all.stream().filter(m -> visibleIds.contains(m.getId())).toList();
            }
        }

        List<PermTreeVO> voList = all.stream().map(item -> {
            PermTreeVO vo = new PermTreeVO();
            vo.setId(item.getId());
            vo.setParentId(item.getParentId());
            vo.setPermName(item.getMenuName());
            vo.setPermType(item.getMenuType());
            vo.setPermCode(item.getPermCode());
            vo.setRoutePath(item.getRoutePath());
            vo.setIconName(item.getIconName());
            vo.setSortOrder(item.getSortOrder());
            return vo;
        }).toList();

        return TreeUtils.buildTree(voList, 0L, PermTreeVO::getId, PermTreeVO::getParentId, PermTreeVO::setChildren);
    }

    /**
     * 查询指定角色当前已授权的菜单与按钮 ID 集合（超管默认返回全量有效启用节点）。
     */
    public List<Long> listPermIdsByRoleId(Long roleId) {
        SysRole role = roleMapper.selectById(roleId);
        if (role != null && LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode())) {
            return filterWithEnabledAncestors(
                    menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getStatusFlag, 1)))
                    .stream().map(SysMenu::getId).toList();
        }
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, roleId))
                .stream().map(SysRoleMenu::getMenuId).toList();
    }

    /**
     * 为角色分配功能菜单与按钮权限，并在事务提交后踢出该角色的在线会话。
     * <p>
     * 约束：超级管理员不可手动修改权限；非超管禁止授予自身未拥有的权限标识。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void grantRolePerms(RoleGrantPermDTO dto) {
        SysRole role = roleMapper.selectById(dto.getRoleId());
        if (role == null) {
            throw new BizException("目标角色不存在");
        }
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode())) {
            throw new BizException("超级管理员默认拥有全站全部权限，无需手动修改");
        }
        LoginUser operator = requireOperator();
        assertRoleWithinOperatorAuthority(role, operator);

        Set<Long> distinctIds = dto.getPermIds() == null
                ? Collections.emptySet()
                : dto.getPermIds().stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (!distinctIds.isEmpty()) {
            List<SysMenu> targetMenus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                    .in(SysMenu::getId, distinctIds));
            if (targetMenus.size() != distinctIds.size()) {
                throw new BizException("所选权限中存在无效或已删除的菜单资源");
            }
            if (!operator.isSuperAdmin()) {
                if (operator.isOnlySecAdmin()) {
                    for (SysMenu m : targetMenus) {
                        if (isAuditOnlyMenu(m)) {
                            throw new BizException("依据三员分立原则，安全保密管理员不允许向自定义角色授予安全审计权限 [" + m.getPermCode() + "]");
                        }
                    }
                } else {
                    Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
                    for (SysMenu m : targetMenus) {
                        if (m.getPermCode() != null && !m.getPermCode().isBlank() && !myPerms.contains(m.getPermCode())) {
                            throw new BizException("权限不足：禁止向角色授予您自身未拥有的权限 [" + m.getPermCode() + "]");
                        }
                    }
                }
            }
        }

        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, dto.getRoleId()));
        LocalDateTime now = LocalDateTime.now();
        for (Long menuId : distinctIds) {
            roleMenuMapper.insert(new SysRoleMenu(dto.getRoleId(), menuId, now));
        }

        kickUsersOfRoleAfterCommit(dto.getRoleId(),
                "您所属的角色 [" + role.getRoleName() + "] 权限已变更，请重新登录加载最新权限");
    }

    /**
     * 登录鉴权权限包（含角色码、功能权限码与预计算的行级数据权限并集）。
     */
    public record UserRolePermBundle(
            Set<String> roleCodes,
            Set<String> permCodes,
            boolean dataScopeAll,
            boolean dataScopeSelfOnly,
            Set<Long> dataScopeDeptIds) {
    }

    /**
     * 登录时聚合用户的启用角色码、有效菜单/按钮权限码及多角色数据权限并集（无角色时降级为仅本人数据权限）。
     */
    public UserRolePermBundle loadRoleAndPermCodesByUserId(Long userId, Long userDeptId) {
        List<SysUserRole> userRoles = userRoleMapper.selectList(
                new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        if (userRoles.isEmpty()) {
            return new UserRolePermBundle(Collections.emptySet(), Collections.emptySet(), false, true, Collections.emptySet());
        }

        Set<Long> roleIds = userRoles.stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
        List<SysRole> activeRoles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                .in(SysRole::getId, roleIds)
                .eq(SysRole::getStatusFlag, 1));
        if (activeRoles.isEmpty()) {
            return new UserRolePermBundle(Collections.emptySet(), Collections.emptySet(), false, true, Collections.emptySet());
        }

        Set<String> roleCodes = activeRoles.stream().map(SysRole::getRoleCode).collect(Collectors.toSet());
        if (roleCodes.contains(LoginUser.SUPER_ADMIN_ROLE)) {
            return new UserRolePermBundle(
                    roleCodes, Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, false, Collections.emptySet());
        }

        // 1. 聚合功能菜单与按钮权限码（校验整条祖先菜单链路均为启用态，防止父目录停用后子按钮权限泄漏）
        Set<Long> activeRoleIds = activeRoles.stream().map(SysRole::getId).collect(Collectors.toSet());
        List<SysRoleMenu> roleMenus = roleMenuMapper.selectList(
                new LambdaQueryWrapper<SysRoleMenu>().in(SysRoleMenu::getRoleId, activeRoleIds));
        Set<String> permCodes = Collections.emptySet();
        if (!roleMenus.isEmpty()) {
            Set<Long> menuIds = roleMenus.stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
            List<SysMenu> allEnabledMenus = filterWithEnabledAncestors(
                    menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getStatusFlag, 1)));
            permCodes = allEnabledMenus.stream()
                    .filter(m -> menuIds.contains(m.getId()))
                    .map(SysMenu::getPermCode)
                    .filter(c -> c != null && !c.isBlank())
                    .collect(Collectors.toSet());
        }

        // 2. 聚合多角色行级数据权限并集（库内异常值按最小权限原则降级为仅本人数据）
        boolean dataScopeAll = false;
        boolean dataScopeSelfOnly = false;
        Set<Long> allowedDeptIds = new HashSet<>();
        for (SysRole r : activeRoles) {
            int scope = safeReadDataScope(r.getDataScope());
            if (scope == DataScopeHelper.SCOPE_ALL) {
                dataScopeAll = true;
                break;
            } else if (scope == DataScopeHelper.SCOPE_CUSTOM_DEPT) {
                allowedDeptIds.addAll(listDeptIdsByRoleId(r.getId()));
            } else if (scope == DataScopeHelper.SCOPE_DEPT_AND_CHILD) {
                if (userDeptId != null) {
                    allowedDeptIds.addAll(deptService.listDeptAndDescendantIds(userDeptId));
                }
            } else if (scope == DataScopeHelper.SCOPE_DEPT_ONLY) {
                if (userDeptId != null) {
                    allowedDeptIds.add(userDeptId);
                }
            } else if (scope == DataScopeHelper.SCOPE_SELF_ONLY) {
                dataScopeSelfOnly = true;
            }
        }
        if (dataScopeAll) {
            return new UserRolePermBundle(roleCodes, permCodes, true, false, Collections.emptySet());
        }
        if (allowedDeptIds.isEmpty()) {
            dataScopeSelfOnly = true;
        }
        return new UserRolePermBundle(roleCodes, permCodes, false, dataScopeSelfOnly, allowedDeptIds);
    }

    /**
     * 角色定义维护权限上限校验（Fail-Closed）：
     * 1. 内置角色（{@code builtinFlag=1} 或 {@code super_admin}）的菜单与属性仅超级管理员可调整，防止非超管修改内置角色自我提权；
     * 2. 自定义角色须满足数据范围与功能权限均不超过操作者自身上限（{@code sec_admin} 不可操作含审计权限的自定义角色）。
     */
    public void assertRoleWithinOperatorAuthority(SysRole role, LoginUser operator) {
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (operator.isSuperAdmin() || role == null) {
            return;
        }
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode())
                || Integer.valueOf(1).equals(role.getBuiltinFlag())) {
            throw new BizException("权限不足：非超级管理员不允许修改系统内置角色 [" + role.getRoleName() + "]");
        }
        assertCustomRoleScopeAndPermsWithinOperator(role, operator, true);
    }

    /**
     * 用户分配角色及目标用户管理的权限上限校验（Fail-Closed）：
     * 1. {@code super_admin} 角色仅系统内置 {@code admin} 可分配与管理；
     * 2. 其余内置三员角色与自定义角色均统一按权限上限放行：超级管理员与安全保密管理员（{@code sec_admin}）可分配所有非超管角色，
     *    其余自定义管理员仅可分配功能权限与数据范围均不超过自身上限的角色。
     */
    public void assertRoleAssignableToUser(SysRole role, LoginUser operator) {
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (role == null) {
            return;
        }
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode())) {
            if (!"admin".equalsIgnoreCase(operator.getUserAccount())) {
                throw new BizException("权限不足：仅系统内置超级管理员允许分配超级管理员角色");
            }
            return;
        }
        if (operator.isSuperAdmin() || operator.isOnlySecAdmin()) {
            return;
        }
        assertCustomRoleScopeAndPermsWithinOperator(role, operator, false);
    }

    private void assertCustomRoleScopeAndPermsWithinOperator(SysRole role, LoginUser operator, boolean blockAuditForSecAdmin) {
        int scope = safeReadDataScope(role.getDataScope());
        Set<Long> customDeptIds = scope == DataScopeHelper.SCOPE_CUSTOM_DEPT
                ? new HashSet<>(listDeptIdsByRoleId(role.getId()))
                : Collections.emptySet();
        assertRoleDataScopeAssignable(scope, customDeptIds, operator);

        // 纵向功能权限上限校验：安全保密管理员管理自定义角色时禁止含审计菜单；其余非超管须满足权限子集
        List<SysRoleMenu> boundMenus = roleMenuMapper.selectList(
                new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, role.getId()));
        if (!boundMenus.isEmpty()) {
            Set<Long> menuIds = boundMenus.stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
            List<SysMenu> menus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().in(SysMenu::getId, menuIds));
            if (blockAuditForSecAdmin && operator.isOnlySecAdmin()) {
                for (SysMenu m : menus) {
                    if (isAuditOnlyMenu(m)) {
                        throw new BizException("依据三员分立原则，安全保密管理员不允许操作含安全审计权限的角色 [" + role.getRoleName() + "]");
                    }
                }
            } else {
                Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
                for (SysMenu m : menus) {
                    String permCode = m.getPermCode();
                    if (permCode != null && !permCode.isBlank() && !myPerms.contains(permCode)) {
                        throw new BizException("权限不足：角色 [" + role.getRoleName() + "] 包含您未拥有的功能权限 [" + permCode + "]");
                    }
                }
            }
        }
    }

    private static boolean isAuditOnlyMenu(SysMenu menu) {
        if (menu == null || menu.getPermCode() == null) {
            return false;
        }
        String code = menu.getPermCode().trim().toLowerCase(Locale.ROOT);
        return "sys:dir:audit".equals(code) || code.startsWith("sys:audit:");
    }

    private record SaveRoleOutcome(Long roleId, int effectiveDataScope, String kickReason) {
    }

    private Set<Long> resolveAndValidateCustomDepts(int dataScope, List<Long> rawDeptIds) {
        if (dataScope != DataScopeHelper.SCOPE_CUSTOM_DEPT) {
            return Collections.emptySet();
        }
        Set<Long> customDeptIds = rawDeptIds == null
                ? Collections.emptySet()
                : rawDeptIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (customDeptIds.isEmpty()) {
            throw new BizException("自定义部门数据权限至少需选择一个部门");
        }
        if (deptService.mapDeptNamesByIds(customDeptIds).size() != customDeptIds.size()) {
            throw new BizException("所选自定义部门中存在无效或已删除的部门");
        }
        return customDeptIds;
    }

    private SaveRoleOutcome createRole(RoleSaveDTO dto, String code, String roleName, int dataScope, SysRole existingByCode) {
        if (existingByCode != null) {
            throw new BizException("角色编码 [" + code + "] 已存在，请勿重复添加");
        }
        SysRole entity = new SysRole();
        entity.setRoleCode(code);
        entity.setRoleName(roleName);
        entity.setDataScope(dataScope);
        entity.setSortOrder(dto.getSortOrder() == null ? 10 : dto.getSortOrder());
        entity.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        entity.setBuiltinFlag(0);
        entity.setRemarkText(dto.getRemarkText());
        entity.setDeletedId(0L);
        roleMapper.insert(entity);
        return new SaveRoleOutcome(entity.getId(), dataScope, null);
    }

    private SaveRoleOutcome updateRole(
            RoleSaveDTO dto,
            String code,
            String roleName,
            int requestedDataScope,
            SysRole existingByCode,
            LoginUser operator) {
        SysRole current = roleMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("角色不存在");
        }
        if (existingByCode != null && !existingByCode.getId().equals(current.getId())) {
            throw new BizException("角色编码 [" + code + "] 已被其他角色占用");
        }
        assertRoleWithinOperatorAuthority(current, operator);
        if (current.getBuiltinFlag() != null && current.getBuiltinFlag() == 1) {
            if (!current.getRoleCode().equalsIgnoreCase(code)) {
                throw new BizException("系统内置角色编码不允许修改");
            }
            if (dto.getStatusFlag() != null && !Integer.valueOf(1).equals(dto.getStatusFlag())) {
                throw new BizException("系统内置角色 [" + current.getRoleName() + "] 不允许停用");
            }
        }
        int effectiveScope = requestedDataScope;
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(current.getRoleCode())) {
            if (!LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(code)
                    || (dto.getStatusFlag() != null && !Integer.valueOf(1).equals(dto.getStatusFlag()))) {
                throw new BizException("系统内置超级管理员角色不可修改编码或停用");
            }
            effectiveScope = DataScopeHelper.SCOPE_ALL;
        }

        Integer targetStatus = dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag();
        boolean statusChanged = !Objects.equals(current.getStatusFlag(), targetStatus);
        boolean codeChanged = !Objects.equals(current.getRoleCode(), code);
        boolean scopeChanged = !Objects.equals(current.getDataScope(), effectiveScope)
                || effectiveScope == DataScopeHelper.SCOPE_CUSTOM_DEPT;

        current.setRoleCode(code);
        current.setRoleName(roleName);
        current.setDataScope(effectiveScope);
        current.setSortOrder(dto.getSortOrder());
        current.setStatusFlag(targetStatus);
        current.setRemarkText(dto.getRemarkText());
        roleMapper.updateById(current);

        String kickReason = null;
        if (statusChanged) {
            kickReason = Integer.valueOf(0).equals(targetStatus)
                    ? "您所属的角色 [" + current.getRoleName() + "] 已被停用，请重新登录"
                    : "您所属的角色 [" + current.getRoleName() + "] 状态已变更，请重新登录加载最新权限";
        } else if (codeChanged || scopeChanged) {
            kickReason = "您所属的角色 [" + current.getRoleName() + "] 权限配置已调整，请重新登录生效";
        }
        return new SaveRoleOutcome(current.getId(), effectiveScope, kickReason);
    }

    private void replaceRoleDepts(Long roleId, int dataScope, Set<Long> customDeptIds) {
        roleDeptMapper.delete(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getRoleId, roleId));
        if (dataScope == DataScopeHelper.SCOPE_CUSTOM_DEPT && !customDeptIds.isEmpty()) {
            LocalDateTime now = LocalDateTime.now();
            for (Long deptId : customDeptIds) {
                roleDeptMapper.insert(new SysRoleDept(roleId, deptId, now));
            }
        }
    }

    /**
     * 校验未删除角色内名称唯一（对含英文字母的名称做忽略大小写比对，抹平 MySQL 与 PostgreSQL 排序规则差异）。
     */
    private void assertRoleNameUnique(String roleName, Long excludeRoleId) {
        List<SysRole> existingRoles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                .select(SysRole::getId, SysRole::getRoleName));
        for (SysRole role : existingRoles) {
            if (role.getRoleName() != null
                    && role.getRoleName().trim().equalsIgnoreCase(roleName)
                    && !Objects.equals(role.getId(), excludeRoleId)) {
                throw new BizException("角色名称 [" + roleName + "] 已存在，请使用其他名称");
            }
        }
    }

    /** 按唯一索引列 role_code（结合逻辑删除）查询角色 */
    private SysRole findByRoleCode(String normalizedCode) {
        return roleMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getRoleCode, normalizedCode));
    }

    private Set<Long> loadOperatorGrantedMenuIds(Long userId) {
        if (userId == null) {
            return Collections.emptySet();
        }
        Set<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRole>()
                        .eq(SysUserRole::getUserId, userId))
                .stream()
                .map(SysUserRole::getRoleId)
                .collect(Collectors.toSet());
        if (roleIds.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Long> enabledRoleIds = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                        .in(SysRole::getId, roleIds)
                        .eq(SysRole::getStatusFlag, 1)
                        .select(SysRole::getId))
                .stream()
                .map(SysRole::getId)
                .collect(Collectors.toSet());
        if (enabledRoleIds.isEmpty()) {
            return Collections.emptySet();
        }
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenu>()
                        .in(SysRoleMenu::getRoleId, enabledRoleIds)
                        .select(SysRoleMenu::getMenuId))
                .stream()
                .map(SysRoleMenu::getMenuId)
                .collect(Collectors.toSet());
    }

    private int validateDataScope(Integer scope) {
        if (scope == null || scope < DataScopeHelper.SCOPE_ALL || scope > DataScopeHelper.SCOPE_SELF_ONLY) {
            throw new BizException("数据权限范围非法，仅支持 1(全部)~5(仅本人)");
        }
        return scope;
    }

    private LoginUser requireOperator() {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        return operator;
    }

    /**
     * 防止非超管通过角色配置将数据范围扩大到自身权限之外（完整覆盖 1~5 级数据权限）。
     */
    private void assertRoleDataScopeAssignable(int dataScope, Set<Long> customDeptIds, LoginUser operator) {
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (operator.isSuperAdmin() || operator.isDataScopeAll()) {
            return;
        }
        if (dataScope == DataScopeHelper.SCOPE_ALL) {
            throw new BizException("权限不足：非全部数据权限管理员不允许设置或操作“全部数据权限”角色");
        }
        Set<Long> allowedDepts = operator.getDataScopeDeptIds();
        if (dataScope == DataScopeHelper.SCOPE_CUSTOM_DEPT) {
            if (allowedDepts == null || !allowedDepts.containsAll(customDeptIds)) {
                throw new BizException("权限不足：自定义部门超出您当前可管理的数据权限范围");
            }
        } else if (dataScope == DataScopeHelper.SCOPE_DEPT_AND_CHILD) {
            if (allowedDepts == null || allowedDepts.isEmpty()) {
                throw new BizException("权限不足：您当前的数据权限范围不允许配置或操作“本部门及以下”范围角色");
            }
            // 校验操作者管辖的部门子树均完整落在其可见范围内，杜绝跨分支挂靠下级部门水平越权
            for (Long deptId : allowedDepts) {
                Set<Long> subTree = deptService.listDeptAndDescendantIds(deptId);
                if (!allowedDepts.containsAll(subTree)) {
                    throw new BizException("权限不足：您当前的数据范围未完整覆盖下级部门，不允许配置或操作“本部门及以下”范围角色");
                }
            }
        } else if (dataScope == DataScopeHelper.SCOPE_DEPT_ONLY) {
            if (allowedDepts == null || allowedDepts.isEmpty()) {
                throw new BizException("权限不足：您当前的数据权限范围不允许配置或操作“仅本部门”范围角色");
            }
        }
    }

    private int safeReadDataScope(Integer scope) {
        if (scope == null || scope < DataScopeHelper.SCOPE_ALL || scope > DataScopeHelper.SCOPE_SELF_ONLY) {
            return DataScopeHelper.SCOPE_SELF_ONLY;
        }
        return scope;
    }

    /**
     * 过滤掉祖先链路存在停用或缺失节点的菜单，防止父目录停用后其下级菜单或按钮权限继续生效。
     */
    private List<SysMenu> filterWithEnabledAncestors(List<SysMenu> enabledMenus) {
        if (enabledMenus == null || enabledMenus.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, SysMenu> byId = new HashMap<>(enabledMenus.size());
        for (SysMenu m : enabledMenus) {
            byId.put(m.getId(), m);
        }
        return enabledMenus.stream().filter(m -> {
            Long pid = m.getParentId();
            int guard = 0;
            while (pid != null && pid != 0L && guard++ < 32) {
                SysMenu parent = byId.get(pid);
                if (parent == null) {
                    return false;
                }
                pid = parent.getParentId();
            }
            return pid == null || pid == 0L;
        }).toList();
    }

    private void kickUsersOfRoleAfterCommit(Long roleId, String reason) {
        List<Long> affectedUserIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getRoleId, roleId))
                .stream()
                .map(SysUserRole::getUserId)
                .distinct()
                .toList();
        if (affectedUserIds.isEmpty()) {
            return;
        }
        TransactionUtils.afterCommit(() -> {
            for (Long uid : affectedUserIds) {
                tokenSessionManager.kickUserSessions(uid, reason);
            }
        });
    }
}
