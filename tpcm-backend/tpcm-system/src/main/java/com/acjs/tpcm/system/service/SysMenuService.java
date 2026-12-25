package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.common.utils.TreeUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.vo.MenuTreeVO;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * 动态菜单与三级按钮权限资源管理服务。
 * <p>
 * 安全不变量（Fail-Closed）：
 * 1. 严禁在任何菜单节点中配置超管通配权限码 {@code *:*:*}；
 * 2. 管理端列表与增删改均按操作者当前权限边界收敛：超级管理员可维护全量菜单，
 *    非超管仅可见并操作自身已拥有的菜单节点及其完整归属子树，禁止挂载至未拥有上级或修改含未拥有子权限的共享目录；
 * 3. 副作用：菜单权限码、启停状态、类型、父级变更或节点删除后，在事务提交后踢出受影响角色的在线会话。
 * </p>
 */
@Service
public class SysMenuService {

    private static final Logger log = LoggerFactory.getLogger(SysMenuService.class);
    private static final int MAX_TREE_DEPTH = 32;
    /** 菜单管理自身入口权限码，禁止停用以防管理员误操作自锁 */
    private static final Set<String> SELF_LOCK_PROTECTED_PERMS = Set.of("sys:menu:view", "sys:menu:update");

    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final TokenSessionManager tokenSessionManager;
    private final SysMenuLicenseSupport menuLicenseSupport;

    public SysMenuService(
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysUserRoleMapper userRoleMapper,
            SysRoleMapper roleMapper,
            TokenSessionManager tokenSessionManager) {
        this(menuMapper, roleMenuMapper, userRoleMapper, roleMapper, tokenSessionManager, SysMenuLicenseSupport.noop());
    }

    @Autowired
    public SysMenuService(
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysUserRoleMapper userRoleMapper,
            SysRoleMapper roleMapper,
            TokenSessionManager tokenSessionManager,
            SysMenuLicenseSupport menuLicenseSupport) {
        this.menuMapper = menuMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
        this.tokenSessionManager = tokenSessionManager;
        this.menuLicenseSupport = menuLicenseSupport == null ? SysMenuLicenseSupport.noop() : menuLicenseSupport;
    }

    /**
     * 管理端查询菜单与按钮权限树（含停用与隐藏节点）。
     * <p>
     * 可见性边界：超管可见全量节点；非超管仅可见自身已授权节点及其上级目录链路，避免暴露高权模块结构；
     * 未登录上下文按 Fail-Closed 返回空列表。
     * </p>
     */
    public List<MenuTreeVO> listManageMenuTree(String keyword) {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            return Collections.emptyList();
        }
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId));
        all = menuLicenseSupport.filterByLicense(all);
        if (all.isEmpty()) {
            return Collections.emptyList();
        }

        List<SysMenu> visibleMenus = operator.isSuperAdmin()
                ? all
                : filterMenusVisibleToOperator(all, operator);
        List<MenuTreeVO> vos = visibleMenus.stream().map(this::toTreeVO).toList();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase(Locale.ROOT);
            return vos.stream()
                    .filter(v -> (v.getMenuName() != null && v.getMenuName().toLowerCase(Locale.ROOT).contains(kw))
                            || (v.getPermCode() != null && v.getPermCode().toLowerCase(Locale.ROOT).contains(kw))
                            || (v.getRoutePath() != null && v.getRoutePath().toLowerCase(Locale.ROOT).contains(kw)))
                    .toList();
        }
        return TreeUtils.buildTree(vos, 0L, MenuTreeVO::getId, MenuTreeVO::getParentId, MenuTreeVO::setChildren);
    }

    /**
     * 构建当前登录人可见的导航菜单与动态路由树（仅返回启用状态的 1-目录 与 2-页面菜单）。
     */
    public List<MenuTreeVO> buildUserNavMenuTree(Long userId, boolean superAdmin) {
        List<SysMenu> rawEnabledNavMenus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .in(SysMenu::getMenuType, 1, 2)
                .eq(SysMenu::getStatusFlag, 1)
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId));
        List<SysMenu> navMenus = menuLicenseSupport.filterByLicense(filterWithEnabledAncestors(rawEnabledNavMenus));
        if (navMenus.isEmpty()) {
            return Collections.emptyList();
        }

        List<SysMenu> allowed;
        if (superAdmin) {
            allowed = navMenus;
        } else {
            Set<Long> grantedMenuIds = loadGrantedMenuIds(userId);
            if (grantedMenuIds.isEmpty()) {
                return Collections.emptyList();
            }
            Set<Long> visibleIds = expandWithAncestors(navMenus, grantedMenuIds);
            allowed = navMenus.stream().filter(m -> visibleIds.contains(m.getId())).toList();
        }

        List<MenuTreeVO> vos = allowed.stream().map(this::toTreeVO).toList();
        List<MenuTreeVO> tree = TreeUtils.buildTree(
                vos, 0L, MenuTreeVO::getId, MenuTreeVO::getParentId, MenuTreeVO::setChildren);
        // 过滤掉无任何子页面的空目录，避免侧边栏出现不可点击空分组
        return pruneEmptyDirectories(tree);
    }

    /**
     * 受控编辑已有菜单/按钮权限节点（仅允许修改展示属性与启停状态）。
     * <p>
     * 菜单结构（parentId/menuType）、权限码（permCode）、路由（routePath）、组件路径（componentPath）与授权模块（licenseModule）
     * 属于出厂元数据，严禁通过本接口新增、删除或篡改。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveMenu(MenuSaveDTO dto) {
        // 一、受控运维校验：仅允许编辑已有菜单节点，禁止新增
        if (dto == null || dto.getId() == null) {
            throw new BizException("菜单资源由系统内置维护，仅支持编辑已有菜单的展示属性与启停状态");
        }
        LoginUser operator = requireOperator();

        // 二、前置条件：目标存在性、平台授权范围与非超管归属/后代覆盖检查
        SysMenu current = menuMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("目标菜单节点不存在");
        }
        if (menuLicenseSupport.isActive() && !menuLicenseSupport.isMenuLicensed(current.getId())) {
            throw new BizException("当前平台授权未包含目标菜单所属功能模块，不允许修改");
        }
        assertMenuUpdateAllowed(current, operator);
        if (Integer.valueOf(0).equals(dto.getStatusFlag())) {
            if (Integer.valueOf(1).equals(current.getMenuType())) {
                throw new BizException("一级目录仅作为分组容器不允许停用，如需隐藏请停用其下对应页面菜单");
            }
            if (SELF_LOCK_PROTECTED_PERMS.contains(StringUtils.trimToNull(current.getPermCode()))) {
                throw new BizException("系统菜单管理入口受保护，不允许停用");
            }
        }

        // 三、核心写入：仅更新安全展示与开关字段，技术关键字段、visibleFlag 与 licenseModule 强制保留库中原值
        Integer oldStatus = current.getStatusFlag();
        applyEditableFieldsToEntity(dto, current);
        menuMapper.updateById(current);

        // 四、后置动作：事务提交后失效授权映射缓存，并在启停状态变更时踢出受影响在线会话
        TransactionUtils.afterCommit(menuLicenseSupport::evictCache);
        if (!Objects.equals(oldStatus, current.getStatusFlag())) {
            Set<Long> affectedMenuIds = collectMenuAndDescendantIds(current.getId());
            kickAffectedUsersAfterCommit(affectedMenuIds, "系统菜单权限配置已变更，请重新登录加载最新权限");
        }
    }

    /**
     * 过滤掉祖先链路存在停用或缺失节点的菜单，防止父目录停用后其下级页面或按钮权限继续生效。
     */
    static List<SysMenu> filterWithEnabledAncestors(List<SysMenu> enabledMenus) {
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
            while (pid != null && pid != 0L && guard++ < MAX_TREE_DEPTH) {
                SysMenu parent = byId.get(pid);
                if (parent == null) {
                    return false;
                }
                pid = parent.getParentId();
            }
            return pid == null || pid == 0L;
        }).toList();
    }

    private void assertMenuUpdateAllowed(SysMenu current, LoginUser operator) {
        if (operator.isSuperAdmin()) {
            return;
        }
        Set<String> myPerms = safePerms(operator);
        Set<Long> grantedIds = null;
        String existingPerm = StringUtils.trimToNull(current.getPermCode());
        if (existingPerm != null && !myPerms.contains(existingPerm)) {
            boolean isOwnDisabledMenu = Integer.valueOf(0).equals(current.getStatusFlag());
            if (isOwnDisabledMenu) {
                grantedIds = loadGrantedMenuIds(operator.getUserId());
            }
            if (!isOwnDisabledMenu || !grantedIds.contains(current.getId())) {
                log.warn("拦截非超管修改未拥有菜单节点: operator={}, menuId={}, permCode={}",
                        operator.getUserAccount(), current.getId(), existingPerm);
                throw new BizException("权限不足：禁止修改或停用您自身未拥有的权限节点 [" + existingPerm + "]");
            }
        }
        // 校验后代权限覆盖性：防止非超管通过修改/隐藏/停用共享父目录（如“系统核心管理”）间接影响其他管理员的高权子菜单
        assertAllDescendantsOwned(current, operator, grantedIds);
        if (existingPerm == null) {
            // 对无 permCode 的节点，仍需校验当前操作者确实持有该节点授权，避免越权篡改他人页面展示或空目录
            if (grantedIds == null) {
                grantedIds = loadGrantedMenuIds(operator.getUserId());
            }
            if (!grantedIds.contains(current.getId())) {
                throw new BizException("权限不足：禁止修改您自身未获授权的菜单节点 [" + current.getMenuName() + "]");
            }
        }
    }

    /**
     * 校验目标节点下所有子孙节点均落在非超管自身权限范围内，
     * 防止通过停用、隐藏（visibleFlag=0）、改路由或移动共享父目录间接破坏其他管理员的高权子菜单。
     * <p>
     * 防坑说明：若目标父菜单本身已处于停用态（{@code statusFlag=0}），重登后其启用态子按钮会因祖先停用而被
     * {@code filterWithEnabledAncestors} 排除在会话 {@code permCodes} 之外；此时只要该子节点在 {@code sys_role_menu}
     * 中确实归属于当前操作者，仍允许操作者重新启用自己先前停用的父菜单。
     * </p>
     */
    private void assertAllDescendantsOwned(SysMenu root, LoginUser operator, Set<Long> cachedGrantedIds) {
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getId, SysMenu::getParentId, SysMenu::getMenuName, SysMenu::getPermCode, SysMenu::getStatusFlag));
        Map<Long, List<SysMenu>> childrenMap = new HashMap<>();
        for (SysMenu m : all) {
            childrenMap.computeIfAbsent(m.getParentId(), k -> new ArrayList<>()).add(m);
        }
        List<SysMenu> directKids = childrenMap.get(root.getId());
        if (directKids == null || directKids.isEmpty()) {
            return;
        }
        Set<String> myPerms = safePerms(operator);
        Set<Long> grantedIds = cachedGrantedIds;
        boolean rootDisabled = Integer.valueOf(0).equals(root.getStatusFlag());
        Set<Long> visited = new HashSet<>();
        record StackEntry(SysMenu node, boolean ancestorDisabled) {
        }
        List<StackEntry> stack = new ArrayList<>();
        for (SysMenu kid : directKids) {
            stack.add(new StackEntry(kid, rootDisabled));
        }
        while (!stack.isEmpty()) {
            StackEntry entry = stack.remove(stack.size() - 1);
            SysMenu child = entry.node();
            if (!visited.add(child.getId())) {
                continue;
            }
            boolean effectivelyDisabled = entry.ancestorDisabled() || Integer.valueOf(0).equals(child.getStatusFlag());
            String perm = StringUtils.trimToNull(child.getPermCode());
            if (perm != null) {
                if (!myPerms.contains(perm)) {
                    if (effectivelyDisabled && grantedIds == null) {
                        grantedIds = loadGrantedMenuIds(operator.getUserId());
                    }
                    if (!effectivelyDisabled || !grantedIds.contains(child.getId())) {
                        throw new BizException("权限不足：该菜单下包含您未拥有的子权限节点 [" + perm + "]，禁止修改状态、可见性或调整层级");
                    }
                }
            } else {
                if (grantedIds == null) {
                    grantedIds = loadGrantedMenuIds(operator.getUserId());
                }
                if (!grantedIds.contains(child.getId())) {
                    throw new BizException("权限不足：该菜单下包含您未获授权的子菜单节点 [" + child.getMenuName() + "]，禁止修改");
                }
            }
            List<SysMenu> nextKids = childrenMap.get(child.getId());
            if (nextKids != null) {
                for (SysMenu next : nextKids) {
                    stack.add(new StackEntry(next, effectivelyDisabled));
                }
            }
        }
    }

    private List<SysMenu> filterMenusVisibleToOperator(List<SysMenu> allMenus, LoginUser operator) {
        Set<String> myPerms = safePerms(operator);
        Set<Long> grantedMenuIds = loadGrantedMenuIds(operator.getUserId());
        Set<Long> ownedIds = new HashSet<>();
        for (SysMenu menu : allMenus) {
            String perm = StringUtils.trimToNull(menu.getPermCode());
            if ((perm != null && myPerms.contains(perm)) || grantedMenuIds.contains(menu.getId())) {
                ownedIds.add(menu.getId());
            }
        }
        if (ownedIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> visibleIds = expandWithAncestors(allMenus, ownedIds);
        return allMenus.stream().filter(m -> visibleIds.contains(m.getId())).toList();
    }

    /** 补齐已命中节点的祖先目录/菜单 ID，避免树形结构断链或孤儿节点被提升为顶层 */
    private Set<Long> expandWithAncestors(List<SysMenu> allMenus, Set<Long> seedIds) {
        Map<Long, SysMenu> byId = new HashMap<>(allMenus.size());
        for (SysMenu m : allMenus) {
            byId.put(m.getId(), m);
        }
        Set<Long> result = new HashSet<>(seedIds);
        for (Long id : seedIds) {
            SysMenu cur = byId.get(id);
            int guard = 0;
            while (cur != null && cur.getParentId() != null && cur.getParentId() != 0L && guard++ < MAX_TREE_DEPTH) {
                result.add(cur.getParentId());
                cur = byId.get(cur.getParentId());
            }
        }
        return result;
    }

    private Set<Long> collectMenuAndDescendantIds(Long rootId) {
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getId, SysMenu::getParentId));
        Map<Long, List<Long>> childrenMap = new HashMap<>();
        for (SysMenu m : all) {
            childrenMap.computeIfAbsent(m.getParentId(), k -> new ArrayList<>()).add(m.getId());
        }
        Set<Long> result = new HashSet<>();
        List<Long> queue = new ArrayList<>();
        queue.add(rootId);
        while (!queue.isEmpty()) {
            Long cur = queue.remove(queue.size() - 1);
            if (result.add(cur)) {
                List<Long> kids = childrenMap.get(cur);
                if (kids != null) {
                    queue.addAll(kids);
                }
            }
        }
        return result;
    }

    private void kickAffectedUsersAfterCommit(Set<Long> menuIds, String reason) {
        if (menuIds == null || menuIds.isEmpty()) {
            return;
        }
        Set<Long> roleIds = roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenu>().in(SysRoleMenu::getMenuId, menuIds))
                .stream().map(SysRoleMenu::getRoleId).collect(Collectors.toSet());
        kickUsersOfRolesAfterCommit(roleIds, reason);
    }

    private void kickUsersOfRolesAfterCommit(Set<Long> roleIds, String reason) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        List<Long> userIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getRoleId, roleIds))
                .stream().map(SysUserRole::getUserId).distinct().toList();
        if (userIds.isEmpty()) {
            return;
        }
        TransactionUtils.afterCommit(() -> {
            for (Long uid : userIds) {
                tokenSessionManager.kickUserSessions(uid, reason);
            }
        });
    }

    private Set<Long> loadGrantedMenuIds(Long userId) {
        if (userId == null) {
            return Collections.emptySet();
        }
        List<SysUserRole> userRoles = userRoleMapper.selectList(
                new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        if (userRoles.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Long> roleIds = userRoles.stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
        Set<Long> activeRoleIds = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                        .in(SysRole::getId, roleIds)
                        .eq(SysRole::getStatusFlag, 1))
                .stream().map(SysRole::getId).collect(Collectors.toSet());
        if (activeRoleIds.isEmpty()) {
            return Collections.emptySet();
        }
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenu>().in(SysRoleMenu::getRoleId, activeRoleIds))
                .stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
    }

    private List<MenuTreeVO> pruneEmptyDirectories(List<MenuTreeVO> nodes) {
        List<MenuTreeVO> cleaned = new ArrayList<>();
        for (MenuTreeVO node : nodes) {
            if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                node.setChildren(pruneEmptyDirectories(node.getChildren()));
            }
            if (Integer.valueOf(1).equals(node.getMenuType())) {
                if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                    cleaned.add(node);
                }
            } else {
                cleaned.add(node);
            }
        }
        return cleaned;
    }

    private LoginUser requireOperator() {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        return operator;
    }

    private static Set<String> safePerms(LoginUser operator) {
        return operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
    }

    private void applyEditableFieldsToEntity(MenuSaveDTO dto, SysMenu entity) {
        entity.setMenuName(dto.getMenuName().trim());
        int type = entity.getMenuType() == null ? 0 : entity.getMenuType();
        if (type == 2) {
            entity.setIconName(StringUtils.trimToNull(dto.getIconName()));
        }
        if (dto.getSortOrder() != null) {
            entity.setSortOrder(dto.getSortOrder());
        }
        // 一级目录不允许停用，visibleFlag 属于出厂配置，始终保留库中原值
        if (type != 1 && dto.getStatusFlag() != null) {
            entity.setStatusFlag(dto.getStatusFlag());
        }
        entity.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
    }

    private MenuTreeVO toTreeVO(SysMenu m) {
        MenuTreeVO vo = new MenuTreeVO();
        vo.setId(m.getId());
        vo.setParentId(m.getParentId());
        vo.setMenuName(m.getMenuName());
        vo.setMenuType(m.getMenuType());
        vo.setPermCode(m.getPermCode());
        vo.setRoutePath(m.getRoutePath());
        vo.setComponentPath(m.getComponentPath());
        vo.setIconName(m.getIconName());
        vo.setVisibleFlag(m.getVisibleFlag());
        vo.setSortOrder(m.getSortOrder());
        vo.setStatusFlag(m.getStatusFlag());
        vo.setRemarkText(m.getRemarkText());
        return vo;
    }
}
