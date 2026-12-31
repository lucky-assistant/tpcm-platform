package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.common.utils.TreeUtils;
import com.acjs.tpcm.framework.audit.AuditContext;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
 * RBAC 角色管理、三级菜单权限树授权与行级数据权限聚合服务。
 * <p>
 * 权限分级与防越权不变量（Fail-Closed）：
 * 1. {@code super_admin} 角色代表系统最高权，受不可变保护：任何管理员均不可修改、停用、删除或篡改其权限；
 *    仅 L0 创世超管（{@code admin}）可将该角色分配给用户；
 * 2. L1 自定义超管可维护除 {@code super_admin} 外的全部内置角色与自定义角色，但不可对外分配 {@code super_admin}；
 * 3. 专职授权官（内置 {@code sec_admin} 角色，或完整授予 {@link LoginUser#SECURITY_GRANT_CORE_PERMS} 的自定义安全员角色）
 *    可查看全量菜单并为自定义角色分配全部菜单、在自身 {@code dataScope} 上限内分配非超管角色，
 *    但严禁修改系统内置角色、严禁超出自身 {@code dataScope}、严禁触碰 {@code super_admin} 与超管账号；
 * 4. 其余所有普通管理员（含 {@code sys_admin}、{@code aud_admin} 与自定义管理员）严格遵循“当前权限上限”原则：
 *    不可修改系统内置角色，不可创建/编辑/删除/授权/分配功能权限（{@code permCodes}）或数据范围（{@code dataScope}）超出自身上限的角色；
 * 5. 副作用：角色状态、编码、数据范围或菜单授权变更后，均在事务提交后踢出该角色的在线会话。
 * </p>
 */
@Service
public class SysRolePermService {

    private static final Logger log = LoggerFactory.getLogger(SysRolePermService.class);
    private static final int MAX_TREE_DEPTH = 32;

    private final SysRoleMapper roleMapper;
    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysRoleDeptMapper roleDeptMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysDeptService deptService;
    private final TokenSessionManager tokenSessionManager;
    private final SysMenuLicenseSupport menuLicenseSupport;

    public SysRolePermService(
            SysRoleMapper roleMapper,
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysRoleDeptMapper roleDeptMapper,
            SysUserRoleMapper userRoleMapper,
            SysDeptService deptService,
            TokenSessionManager tokenSessionManager) {
        this(roleMapper, menuMapper, roleMenuMapper, roleDeptMapper, userRoleMapper,
                deptService, tokenSessionManager, SysMenuLicenseSupport.noop());
    }

    @Autowired
    public SysRolePermService(
            SysRoleMapper roleMapper,
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysRoleDeptMapper roleDeptMapper,
            SysUserRoleMapper userRoleMapper,
            SysDeptService deptService,
            TokenSessionManager tokenSessionManager,
            SysMenuLicenseSupport menuLicenseSupport) {
        this.roleMapper = roleMapper;
        this.menuMapper = menuMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.roleDeptMapper = roleDeptMapper;
        this.userRoleMapper = userRoleMapper;
        this.deptService = deptService;
        this.tokenSessionManager = tokenSessionManager;
        this.menuLicenseSupport = menuLicenseSupport == null ? SysMenuLicenseSupport.noop() : menuLicenseSupport;
    }

    /**
     * 查询角色管理列表（按操作者权限分层过滤：超管看全部，非超管仅见自身持有角色及权限上限内的角色）。
     */
    public List<SysRole> listAllRoles() {
        return listAllRoles(null, null);
    }

    /**
     * 按关键字（角色名/编码）与状态筛选角色列表。
     */
    public List<SysRole> listAllRoles(String keyword, Integer statusFlag) {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<SysRole>()
                .orderByAsc(SysRole::getSortOrder)
                .orderByAsc(SysRole::getId);
        if (!operator.isSuperAdmin()) {
            wrapper.ne(SysRole::getRoleCode, LoginUser.SUPER_ADMIN_ROLE);
        }
        if (statusFlag != null) {
            wrapper.eq(SysRole::getStatusFlag, statusFlag);
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(SysRole::getRoleName, kw).or().like(SysRole::getRoleCode, kw));
        }
        List<SysRole> candidates = roleMapper.selectList(wrapper);
        if (operator.isSuperAdmin() || candidates.isEmpty()) {
            return candidates;
        }
        return filterRolesVisibleToNonSuperAdmin(candidates, operator, true);
    }

    /**
     * 查询可分配的启用态角色列表（用于用户分配角色下拉框）。
     * <p>
     * 契约：
     * - L0 创世超管可见全部启用角色（含 {@code super_admin}）；
     * - L1 自定义超管可见除 {@code super_admin} 外的全部启用角色；
     * - L2 普通管理员仅可见功能权限与数据范围均不超过自身上限的启用角色。
     * </p>
     */
    public List<SysRole> listEnabledRoles() {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getStatusFlag, 1)
                .orderByAsc(SysRole::getSortOrder)
                .orderByAsc(SysRole::getId);
        if (!operator.isBuiltinSuperAdmin()) {
            wrapper.ne(SysRole::getRoleCode, LoginUser.SUPER_ADMIN_ROLE);
        }
        List<SysRole> candidates = roleMapper.selectList(wrapper);
        if (operator.isSuperAdmin() || candidates.isEmpty()) {
            return candidates;
        }
        return filterRolesVisibleToNonSuperAdmin(candidates, operator, false);
    }

    /**
     * 查询指定角色绑定的自定义数据权限部门 ID 列表（供角色编辑弹窗回显，校验读取权限防 IDOR）。
     */
    public List<Long> listDeptIdsByRoleId(Long roleId) {
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) {
            return Collections.emptyList();
        }
        assertRoleReadableByOperator(role, requireOperator());
        return loadDeptIdsByRoleId(roleId);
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
     * 流程按“校验 -> 前置权限与唯一性检查 -> 核心写入 -> 关联表与会话失效后置动作”组织。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveRole(RoleSaveDTO dto) {
        // 一、参数归一化与格式校验
        String code = dto.getRoleCode().trim().toLowerCase(Locale.ROOT);
        String roleName = dto.getRoleName().trim();
        int dataScope = validateDataScope(dto.getDataScope());
        Set<Long> customDeptIds = resolveAndValidateCustomDepts(dataScope, dto.getDeptIds());

        // 二、前置条件：操作者身份、数据范围上限与编码/名称唯一性检查
        LoginUser operator = requireOperator();
        assertRoleDataScopeAssignable(dataScope, customDeptIds, operator);

        SysRole existingByCode = findByRoleCode(code);
        assertRoleNameUnique(roleName, dto.getId());

        // 三、核心写入（新增 / 更新分离）
        SaveRoleOutcome outcome = (dto.getId() == null)
                ? createRole(dto, code, roleName, dataScope, existingByCode)
                : updateRole(dto, code, roleName, dataScope, existingByCode, operator);

        // 四、后置动作：同步自定义部门关联并在事务提交后踢出受影响在线会话
        replaceRoleDepts(outcome.roleId(), outcome.effectiveDataScope(), customDeptIds);
        if (outcome.kickReason() != null) {
            kickUsersOfRoleAfterCommit(outcome.roleId(), outcome.kickReason());
        }
    }

    /**
     * 逻辑删除自定义角色并清理其菜单与自定义部门关联（目标不存在时幂等返回）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long roleId) {
        // 一、加载目标（幂等兜底）
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) {
            return;
        }
        // 二、前置条件：内置角色保护、操作者权限上限、无绑定用户约束
        if (isSuperAdminRole(role) || isBuiltinRole(role)) {
            throw new BizException("系统内置角色 [" + role.getRoleName() + "] 不允许删除");
        }
        assertRoleWithinOperatorAuthority(role, requireOperator());
        long boundUsers = userRoleMapper.selectCount(
                new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getRoleId, roleId));
        if (boundUsers > 0) {
            throw new BizException("该角色下仍绑定有 " + boundUsers + " 名用户，请先解除绑定后再删除");
        }

        AuditContext.setSummary("删除自定义角色「" + role.getRoleName() + "」（编码=" + role.getRoleCode() + ", ID=" + roleId + "）");
        // 三、核心写入：逻辑删除主表并清理子表
        roleMapper.deleteById(roleId);
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, roleId));
        roleDeptMapper.delete(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getRoleId, roleId));
    }

    /**
     * 查询当前操作者可见的三级菜单权限树（供角色授权页勾选）。
     * <p>
     * 权限收敛：
     * - 超管（L0/L1）与专职安全授权官（{@code sec_admin}）可见全量启用菜单，便于统一编排自定义角色；
     * - 其余普通管理员仅可见自身当前已拥有的权限子树及其祖先目录，从展示层与接口层双端杜绝越权授出高权菜单。
     * </p>
     */
    public List<PermTreeVO> listFullPermTree() {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            return Collections.emptyList();
        }
        List<SysMenu> all = menuLicenseSupport.filterByLicense(
                SysMenuService.filterWithEnabledAncestors(menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                        .eq(SysMenu::getStatusFlag, 1)
                        .orderByAsc(SysMenu::getSortOrder)
                        .orderByAsc(SysMenu::getId))));
        if (all.isEmpty()) {
            return Collections.emptyList();
        }

        if (!operator.isSuperAdmin() && !operator.isSecurityGrantAdmin()) {
            Set<Long> visibleIds = resolveOperatorVisibleMenuIds(all, operator);
            all = all.stream().filter(m -> visibleIds.contains(m.getId())).toList();
        }

        List<PermTreeVO> voList = all.stream().map(this::toPermTreeVO).toList();
        List<PermTreeVO> tree = TreeUtils.buildTree(voList, 0L, PermTreeVO::getId, PermTreeVO::getParentId, PermTreeVO::setChildren);
        return menuLicenseSupport.isActive() ? pruneEmptyPermDirectories(tree) : tree;
    }

    /**
     * 查询指定角色当前已授权的菜单与按钮 ID 集合（超管角色默认返回全量有效启用节点；非超管不可探测高权角色）。
     */
    public List<Long> listPermIdsByRoleId(Long roleId) {
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) {
            return Collections.emptyList();
        }
        assertRoleReadableByOperator(role, requireOperator());
        if (isSuperAdminRole(role)) {
            return menuLicenseSupport.filterByLicense(
                            SysMenuService.filterWithEnabledAncestors(
                                    menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getStatusFlag, 1))))
                    .stream().map(SysMenu::getId).toList();
        }
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, roleId))
                .stream().map(SysRoleMenu::getMenuId).toList();
    }

    /**
     * 为角色分配功能菜单与按钮权限，并在事务提交后踢出该角色的在线会话。
     * <p>
     * 安全不变量：
     * 1. {@code super_admin} 不可手动改权；内置角色仅超管可改权；
     * 2. 非超管仅可授予自身当前已拥有的权限标识与菜单节点，禁止为角色赋予高于自身的功能权限。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void grantRolePerms(RoleGrantPermDTO dto) {
        // 一、前置条件：角色存在性、不可变超管拦截、操作者权限上限
        SysRole role = roleMapper.selectById(dto.getRoleId());
        if (role == null) {
            throw new BizException("目标角色不存在");
        }
        if (isSuperAdminRole(role)) {
            throw new BizException("超级管理员默认拥有全站全部权限，无需手动修改");
        }
        LoginUser operator = requireOperator();
        assertRoleWithinOperatorAuthority(role, operator);

        // 二、校验目标菜单资源均存在且未超出操作者自身功能权限集合
        Set<Long> distinctIds = dto.getPermIds() == null
                ? Collections.emptySet()
                : dto.getPermIds().stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (!distinctIds.isEmpty()) {
            List<SysMenu> targetMenus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                    .in(SysMenu::getId, distinctIds));
            if (targetMenus.size() != distinctIds.size()) {
                throw new BizException("所选权限中存在无效或已删除的菜单资源");
            }
            if (menuLicenseSupport.isActive() && !menuLicenseSupport.areAllMenusLicensed(distinctIds)) {
                throw new BizException("所选权限包含当前平台未授权的功能模块");
            }
            if (!operator.isSuperAdmin() && !operator.isSecurityGrantAdmin()) {
                assertMenusOwnedByOperator(targetMenus, operator, role.getRoleName(), true);
            }
        }

        // 三、核心写入：替换角色菜单关联
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, dto.getRoleId()));
        LocalDateTime now = LocalDateTime.now();
        for (Long menuId : distinctIds) {
            roleMenuMapper.insert(new SysRoleMenu(dto.getRoleId(), menuId, now));
        }

        // 四、后置动作：事务提交后强制踢出绑定该角色的在线会话，使新权限立即可见且旧权限立即失效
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
            return emptySelfOnlyBundle();
        }

        Set<Long> roleIds = userRoles.stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
        List<SysRole> activeRoles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                .in(SysRole::getId, roleIds)
                .eq(SysRole::getStatusFlag, 1));
        if (activeRoles.isEmpty()) {
            return emptySelfOnlyBundle();
        }

        Set<String> roleCodes = activeRoles.stream().map(SysRole::getRoleCode).collect(Collectors.toSet());
        if (roleCodes.contains(LoginUser.SUPER_ADMIN_ROLE)) {
            return new UserRolePermBundle(
                    roleCodes, Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, false, Collections.emptySet());
        }

        Set<String> permCodes = aggregateMenuPermCodes(activeRoles);
        DataScopeUnion scopeUnion = aggregateDataScope(activeRoles, userDeptId);
        return new UserRolePermBundle(
                roleCodes, permCodes, scopeUnion.all(), scopeUnion.selfOnly(), scopeUnion.deptIds());
    }

    /**
     * 角色定义维护权限上限校验（Fail-Closed）：
     * 1. {@code super_admin} 角色任何管理员均不可修改；
     * 2. 其余系统内置角色（{@code builtinFlag=1}）仅超级管理员可调整，防止非超管修改内置角色自我提权；
     * 3. 自定义角色须满足数据范围与功能权限均不超过操作者自身当前上限。
     */
    public void assertRoleWithinOperatorAuthority(SysRole role, LoginUser operator) {
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (role == null) {
            return;
        }
        if (isSuperAdminRole(role)) {
            throw new BizException("系统内置超级管理员角色受最高保护，不允许修改");
        }
        if (operator.isSuperAdmin()) {
            return;
        }
        if (isBuiltinRole(role)) {
            throw new BizException("权限不足：非超级管理员不允许修改系统内置角色 [" + role.getRoleName() + "]");
        }
        assertRoleScopeAndPermsWithinOperator(role, operator);
    }

    /**
     * 用户分配角色及操作目标用户时的角色权限上限校验（Fail-Closed）：
     * 1. {@code super_admin} 角色仅 L0 创世超管（{@code admin}）可分配与管理；
     * 2. L0 与 L1 超级管理员可分配或管理除 {@code super_admin} 外的全部角色；
     * 3. L2 普通管理员（含三员与自定义管理员）仅可分配或管理功能权限与数据范围均不超过自身当前上限的角色，
     *    严禁向他人授予自身未拥有的权限或操纵更高权限账号。
     */
    public void assertRoleAssignableToUser(SysRole role, LoginUser operator) {
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (role == null) {
            return;
        }
        if (isSuperAdminRole(role)) {
            if (!operator.isBuiltinSuperAdmin()) {
                log.warn("拦截非创世超管尝试分配/操作 super_admin 角色: operator={}", operator.getUserAccount());
                throw new BizException("权限不足：仅内置创世超级管理员允许分配或操作超级管理员角色");
            }
            return;
        }
        if (operator.isSuperAdmin()) {
            return;
        }
        assertRoleScopeAndPermsWithinOperator(role, operator);
    }

    private void assertRoleReadableByOperator(SysRole role, LoginUser operator) {
        if (operator.isSuperAdmin()) {
            return;
        }
        if (isSuperAdminRole(role)) {
            throw new BizException("权限不足：无权查看超级管理员角色配置");
        }
        Set<String> ownRoleCodes = operator.getRoleCodes() == null ? Collections.emptySet() : operator.getRoleCodes();
        if (role.getRoleCode() != null && ownRoleCodes.contains(role.getRoleCode())) {
            return;
        }
        assertRoleScopeAndPermsWithinOperator(role, operator);
    }

    private void assertRoleScopeAndPermsWithinOperator(SysRole role, LoginUser operator) {
        // 一、所有非超管（包括专职授权官 sec_admin）均严格受限于自身数据权限范围，防止横向或全量数据范围扩张
        int scope = safeReadDataScope(role.getDataScope());
        Set<Long> customDeptIds = scope == DataScopeHelper.SCOPE_CUSTOM_DEPT
                ? new HashSet<>(loadDeptIdsByRoleId(role.getId()))
                : Collections.emptySet();
        assertRoleDataScopeAssignable(scope, customDeptIds, operator);

        // 二、专职授权官可操作/分配数据范围合法的非超管角色；其余普通管理员须进一步满足功能权限子集约束
        if (operator.isSecurityGrantAdmin()) {
            return;
        }
        List<SysRoleMenu> boundMenus = roleMenuMapper.selectList(
                new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, role.getId()));
        if (boundMenus.isEmpty()) {
            return;
        }
        Set<Long> menuIds = boundMenus.stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
        List<SysMenu> menus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().in(SysMenu::getId, menuIds));
        assertMenusOwnedByOperator(menus, operator, role.getRoleName(), false);
    }

    /**
     * 校验非超管操作者对一组菜单资源的完全所有权：
     * - 声明了 permCode 的节点必须命中操作者当前会话的 {@code permCodes}；
     * - 未声明 permCode 的页面/按钮节点必须落在操作者当前有效角色已授权的菜单 ID 集合中；
     * - 无 permCode 的纯目录节点（menuType=1）在作为已拥有子节点的祖先链路时允许放行，避免前端树自动勾选父目录失败。
     */
    private void assertMenusOwnedByOperator(
            List<SysMenu> menus, LoginUser operator, String roleName, boolean isGrantAction) {
        Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
        Set<Long> ownMenuIds = null;
        Set<Long> parentIdsOfChecked = null;
        for (SysMenu m : menus) {
            String permCode = StringUtils.trimToNull(m.getPermCode());
            if (permCode != null) {
                if (!myPerms.contains(permCode)) {
                    log.warn("拦截非超管功能权限越权: operator={}, role={}, permCode={}",
                            operator.getUserAccount(), roleName, permCode);
                    String msg = isGrantAction
                            ? "权限不足：禁止向角色授予您自身未拥有的权限 [" + permCode + "]"
                            : "权限不足：角色 [" + roleName + "] 包含您未拥有的功能权限 [" + permCode + "]";
                    throw new BizException(msg);
                }
                continue;
            }
            if (ownMenuIds == null) {
                ownMenuIds = loadOperatorGrantedMenuIds(operator.getUserId());
            }
            if (ownMenuIds.contains(m.getId())) {
                continue;
            }
            if (Integer.valueOf(1).equals(m.getMenuType())) {
                if (parentIdsOfChecked == null) {
                    parentIdsOfChecked = menus.stream()
                            .map(SysMenu::getParentId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                }
                if (parentIdsOfChecked.contains(m.getId())) {
                    continue;
                }
            }
            String msg = isGrantAction
                    ? "权限不足：禁止向角色授予您自身未获授权的菜单资源 [" + m.getMenuName() + "]"
                    : "权限不足：角色 [" + roleName + "] 包含您未获授权的菜单资源 [" + m.getMenuName() + "]";
            throw new BizException(msg);
        }
    }

    private List<SysRole> filterRolesVisibleToNonSuperAdmin(
            List<SysRole> candidates, LoginUser operator, boolean includeOwnHeldRoles) {
        Set<String> ownRoleCodes = operator.getRoleCodes() == null ? Collections.emptySet() : operator.getRoleCodes();
        return candidates.stream()
                .filter(role -> {
                    if (includeOwnHeldRoles && role.getRoleCode() != null && ownRoleCodes.contains(role.getRoleCode())) {
                        return true;
                    }
                    try {
                        assertRoleScopeAndPermsWithinOperator(role, operator);
                        return true;
                    } catch (BizException ex) {
                        return false;
                    }
                })
                .toList();
    }

    private Set<Long> resolveOperatorVisibleMenuIds(List<SysMenu> enabledMenus, LoginUser operator) {
        Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
        Set<Long> ownMenuIds = loadOperatorGrantedMenuIds(operator.getUserId());
        Map<Long, SysMenu> menuById = new HashMap<>(enabledMenus.size());
        Set<Long> ownedIds = new HashSet<>();
        for (SysMenu m : enabledMenus) {
            menuById.put(m.getId(), m);
            String permCode = StringUtils.trimToNull(m.getPermCode());
            if ((permCode != null && myPerms.contains(permCode)) || ownMenuIds.contains(m.getId())) {
                ownedIds.add(m.getId());
            }
        }
        Set<Long> visibleIds = new HashSet<>(ownedIds);
        // 补齐已拥有权限节点的祖先目录/菜单，保证树形展示不断链
        for (Long id : ownedIds) {
            SysMenu cur = menuById.get(id);
            int guard = 0;
            while (cur != null && cur.getParentId() != null && cur.getParentId() != 0L && guard++ < MAX_TREE_DEPTH) {
                visibleIds.add(cur.getParentId());
                cur = menuById.get(cur.getParentId());
            }
        }
        return visibleIds;
    }

    private Set<String> aggregateMenuPermCodes(List<SysRole> activeRoles) {
        Set<Long> activeRoleIds = activeRoles.stream().map(SysRole::getId).collect(Collectors.toSet());
        List<SysRoleMenu> roleMenus = roleMenuMapper.selectList(
                new LambdaQueryWrapper<SysRoleMenu>().in(SysRoleMenu::getRoleId, activeRoleIds));
        if (roleMenus.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Long> menuIds = roleMenus.stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
        // 校验整条祖先菜单链路均为启用态且已获平台授权，防止父目录停用或未授权模块权限码泄漏
        List<SysMenu> allEnabledMenus = menuLicenseSupport.filterByLicense(
                SysMenuService.filterWithEnabledAncestors(
                        menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getStatusFlag, 1))));
        return allEnabledMenus.stream()
                .filter(m -> menuIds.contains(m.getId()))
                .map(SysMenu::getPermCode)
                .filter(c -> c != null && !c.isBlank())
                .collect(Collectors.toSet());
    }

    private record DataScopeUnion(boolean all, boolean selfOnly, Set<Long> deptIds) {
    }

    private DataScopeUnion aggregateDataScope(List<SysRole> activeRoles, Long userDeptId) {
        boolean dataScopeSelfOnly = false;
        Set<Long> allowedDeptIds = new HashSet<>();
        for (SysRole r : activeRoles) {
            int scope = safeReadDataScope(r.getDataScope());
            if (scope == DataScopeHelper.SCOPE_ALL) {
                return new DataScopeUnion(true, false, Collections.emptySet());
            } else if (scope == DataScopeHelper.SCOPE_CUSTOM_DEPT) {
                allowedDeptIds.addAll(loadDeptIdsByRoleId(r.getId()));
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
        if (allowedDeptIds.isEmpty()) {
            dataScopeSelfOnly = true;
        }
        return new DataScopeUnion(false, dataScopeSelfOnly, allowedDeptIds);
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
        if (LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(code)) {
            throw new BizException("角色编码 [" + code + "] 为系统保留编码，不允许创建");
        }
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
        entity.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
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
        if (isSuperAdminRole(current)) {
            throw new BizException("系统内置超级管理员角色受最高保护，不允许修改");
        }
        if (existingByCode != null && !existingByCode.getId().equals(current.getId())) {
            throw new BizException("角色编码 [" + code + "] 已被其他角色占用");
        }
        assertRoleWithinOperatorAuthority(current, operator);
        if (isBuiltinRole(current)) {
            if (!current.getRoleCode().equalsIgnoreCase(code)) {
                throw new BizException("系统内置角色编码不允许修改");
            }
            if (dto.getStatusFlag() != null && !Integer.valueOf(1).equals(dto.getStatusFlag())) {
                throw new BizException("系统内置角色 [" + current.getRoleName() + "] 不允许停用");
            }
        }

        Integer targetStatus = dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag();
        boolean statusChanged = !Objects.equals(current.getStatusFlag(), targetStatus);
        boolean codeChanged = !Objects.equals(current.getRoleCode(), code);
        boolean scopeChanged = !Objects.equals(current.getDataScope(), requestedDataScope)
                || requestedDataScope == DataScopeHelper.SCOPE_CUSTOM_DEPT;

        current.setRoleCode(code);
        current.setRoleName(roleName);
        current.setDataScope(requestedDataScope);
        current.setSortOrder(dto.getSortOrder() == null ? current.getSortOrder() : dto.getSortOrder());
        current.setStatusFlag(targetStatus);
        current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        roleMapper.updateById(current);

        String kickReason = null;
        if (statusChanged) {
            kickReason = Integer.valueOf(0).equals(targetStatus)
                    ? "您所属的角色 [" + current.getRoleName() + "] 已被停用，请重新登录"
                    : "您所属的角色 [" + current.getRoleName() + "] 状态已变更，请重新登录加载最新权限";
        } else if (codeChanged || scopeChanged) {
            kickReason = "您所属的角色 [" + current.getRoleName() + "] 权限配置已调整，请重新登录生效";
        }
        return new SaveRoleOutcome(current.getId(), requestedDataScope, kickReason);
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

    private List<Long> loadDeptIdsByRoleId(Long roleId) {
        return roleDeptMapper.selectList(new LambdaQueryWrapper<SysRoleDept>().eq(SysRoleDept::getRoleId, roleId))
                .stream()
                .map(SysRoleDept::getDeptId)
                .toList();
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

    private static boolean isSuperAdminRole(SysRole role) {
        return role != null && LoginUser.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleCode());
    }

    private static boolean isBuiltinRole(SysRole role) {
        return role != null && Integer.valueOf(1).equals(role.getBuiltinFlag());
    }

    private static UserRolePermBundle emptySelfOnlyBundle() {
        return new UserRolePermBundle(Collections.emptySet(), Collections.emptySet(), false, true, Collections.emptySet());
    }

    private int safeReadDataScope(Integer scope) {
        if (scope == null || scope < DataScopeHelper.SCOPE_ALL || scope > DataScopeHelper.SCOPE_SELF_ONLY) {
            return DataScopeHelper.SCOPE_SELF_ONLY;
        }
        return scope;
    }

    private List<PermTreeVO> pruneEmptyPermDirectories(List<PermTreeVO> nodes) {
        List<PermTreeVO> cleaned = new ArrayList<>();
        for (PermTreeVO node : nodes) {
            if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                node.setChildren(pruneEmptyPermDirectories(node.getChildren()));
            }
            if (Integer.valueOf(1).equals(node.getPermType())) {
                if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                    cleaned.add(node);
                }
            } else {
                cleaned.add(node);
            }
        }
        return cleaned;
    }

    private PermTreeVO toPermTreeVO(SysMenu item) {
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
