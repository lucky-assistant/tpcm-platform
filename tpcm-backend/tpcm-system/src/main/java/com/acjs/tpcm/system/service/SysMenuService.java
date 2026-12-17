package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.common.utils.TreeUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.vo.MenuTreeVO;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 动态菜单与三级按钮权限资源管理服务
 */
@Service
public class SysMenuService {

    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final TokenSessionManager tokenSessionManager;

    public SysMenuService(
            SysMenuMapper menuMapper,
            SysRoleMenuMapper roleMenuMapper,
            SysUserRoleMapper userRoleMapper,
            SysRoleMapper roleMapper,
            TokenSessionManager tokenSessionManager) {
        this.menuMapper = menuMapper;
        this.roleMenuMapper = roleMenuMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
        this.tokenSessionManager = tokenSessionManager;
    }

    /**
     * 管理端查询全量菜单与按钮权限树（含停用与隐藏节点）
     */
    public List<MenuTreeVO> listManageMenuTree(String keyword) {
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId));
        List<MenuTreeVO> vos = all.stream().map(this::toTreeVO).toList();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase();
            return vos.stream()
                    .filter(v -> (v.getMenuName() != null && v.getMenuName().toLowerCase().contains(kw))
                            || (v.getPermCode() != null && v.getPermCode().toLowerCase().contains(kw))
                            || (v.getRoutePath() != null && v.getRoutePath().toLowerCase().contains(kw)))
                    .toList();
        }
        return TreeUtils.buildTree(vos, 0L, MenuTreeVO::getId, MenuTreeVO::getParentId, MenuTreeVO::setChildren);
    }

    /**
     * 构建当前登录人可见的导航菜单与动态路由树（仅返回启用状态的 1-目录 与 2-页面菜单）
     */
    public List<MenuTreeVO> buildUserNavMenuTree(Long userId, boolean superAdmin) {
        List<SysMenu> rawEnabledNavMenus = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .in(SysMenu::getMenuType, 1, 2)
                .eq(SysMenu::getStatusFlag, 1)
                .orderByAsc(SysMenu::getSortOrder)
                .orderByAsc(SysMenu::getId));
        if (rawEnabledNavMenus.isEmpty()) {
            return Collections.emptyList();
        }
        // 剔除父目录已被停用的孤儿节点，防止 TreeUtils 将其错误提升为顶级菜单
        Map<Long, SysMenu> enabledById = new HashMap<>(rawEnabledNavMenus.size());
        for (SysMenu m : rawEnabledNavMenus) {
            enabledById.put(m.getId(), m);
        }
        List<SysMenu> navMenus = rawEnabledNavMenus.stream().filter(m -> {
            Long pid = m.getParentId();
            int guard = 0;
            while (pid != null && pid != 0L && guard++ < 32) {
                SysMenu parent = enabledById.get(pid);
                if (parent == null) {
                    return false;
                }
                pid = parent.getParentId();
            }
            return pid == null || pid == 0L;
        }).toList();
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
            // 自动补齐已授权页面菜单的上级目录节点，确保侧边栏层级完整
            Map<Long, SysMenu> byId = new HashMap<>();
            for (SysMenu m : navMenus) {
                byId.put(m.getId(), m);
            }
            Set<Long> finalIds = new HashSet<>();
            for (SysMenu m : navMenus) {
                if (grantedMenuIds.contains(m.getId())) {
                    finalIds.add(m.getId());
                    Long pid = m.getParentId();
                    while (pid != null && pid != 0L && byId.containsKey(pid)) {
                        finalIds.add(pid);
                        pid = byId.get(pid).getParentId();
                    }
                }
            }
            allowed = navMenus.stream().filter(m -> finalIds.contains(m.getId())).toList();
        }

        List<MenuTreeVO> vos = allowed.stream().map(this::toTreeVO).toList();
        List<MenuTreeVO> tree = TreeUtils.buildTree(
                vos, 0L, MenuTreeVO::getId, MenuTreeVO::getParentId, MenuTreeVO::setChildren);
        // 过滤掉无任何子菜单的空目录
        return pruneEmptyDirectories(tree);
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveMenu(MenuSaveDTO dto) {
        Long parentId = dto.getParentId() == null ? 0L : dto.getParentId();
        int type = dto.getMenuType();
        if (type < 1 || type > 3) {
            throw new BizException("菜单资源类型非法（仅支持 1-目录、2-页面菜单、3-功能按钮）");
        }
        if (type == 2 && (dto.getRoutePath() == null || dto.getRoutePath().isBlank())) {
            throw new BizException("页面菜单必须配置路由地址（routePath）");
        }
        String newPerm = dto.getPermCode() == null || dto.getPermCode().isBlank() ? null : dto.getPermCode().trim();
        if (LoginUser.ALL_PERMISSION_WILDCARD.equals(newPerm)) {
            throw new BizException("禁止在菜单节点中配置超级管理员通配权限码 [*:*:*]");
        }
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (!operator.isSuperAdmin() && newPerm != null) {
            Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
            if (!myPerms.contains(newPerm)) {
                throw new BizException("权限不足：禁止配置您自身未拥有的权限标识 [" + newPerm + "]");
            }
        }
        if (parentId != 0L) {
            SysMenu parent = menuMapper.selectById(parentId);
            if (parent == null) {
                throw new BizException("所选上级菜单不存在");
            }
            if (Integer.valueOf(3).equals(parent.getMenuType())) {
                throw new BizException("功能按钮节点下不允许挂载子菜单或子按钮");
            }
        }

        if (dto.getId() == null) {
            SysMenu entity = new SysMenu();
            applyDtoToEntity(dto, parentId, entity);
            menuMapper.insert(entity);
        } else {
            SysMenu current = menuMapper.selectById(dto.getId());
            if (current == null) {
                throw new BizException("目标菜单节点不存在");
            }
            if (!operator.isSuperAdmin()) {
                Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
                String existingPerm = current.getPermCode();
                if (existingPerm != null && !existingPerm.isBlank() && !myPerms.contains(existingPerm)) {
                    throw new BizException("权限不足：禁止修改或停用您自身未拥有的权限节点 [" + existingPerm + "]");
                }
                Integer newStatus = dto.getStatusFlag() == null ? 1 : dto.getStatusFlag();
                boolean structuralChange = !Objects.equals(current.getStatusFlag(), newStatus)
                        || !Objects.equals(current.getParentId(), parentId)
                        || !Objects.equals(current.getMenuType(), type);
                if (structuralChange) {
                    assertDescendantPermsOwned(current.getId(), myPerms);
                }
            }
            if (current.getId().equals(parentId)) {
                throw new BizException("上级菜单不能选择自身");
            }
            if (isDescendant(current.getId(), parentId)) {
                throw new BizException("上级菜单不能选择当前节点的子菜单");
            }
            if (type == 3) {
                long childCount = menuMapper.selectCount(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getParentId, current.getId()));
                if (childCount > 0) {
                    throw new BizException("该节点下仍存在 " + childCount + " 个子菜单或按钮，不允许修改为功能按钮类型");
                }
            }
            String oldPerm = current.getPermCode();
            Integer oldStatus = current.getStatusFlag();
            Integer oldType = current.getMenuType();
            Long oldParentId = current.getParentId();

            applyDtoToEntity(dto, parentId, current);
            menuMapper.updateById(current);

            boolean permOrVisibilityChanged = !Objects.equals(oldPerm, current.getPermCode())
                    || !Objects.equals(oldStatus, current.getStatusFlag())
                    || !Objects.equals(oldType, current.getMenuType())
                    || !Objects.equals(oldParentId, current.getParentId());
            if (permOrVisibilityChanged) {
                Set<Long> affectedMenuIds = collectMenuAndDescendantIds(current.getId());
                kickAffectedUsersAfterCommit(affectedMenuIds, "系统菜单权限配置已变更，请重新登录加载最新权限");
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteMenu(Long id) {
        SysMenu menu = menuMapper.selectById(id);
        if (menu == null) {
            return;
        }
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        if (!operator.isSuperAdmin()) {
            String existingPerm = menu.getPermCode();
            if (existingPerm != null && !existingPerm.isBlank()) {
                Set<String> myPerms = operator.getPermCodes() == null ? Collections.emptySet() : operator.getPermCodes();
                if (!myPerms.contains(existingPerm)) {
                    throw new BizException("权限不足：禁止删除您自身未拥有的权限节点 [" + existingPerm + "]");
                }
            }
        }
        long childCount = menuMapper.selectCount(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getParentId, id));
        if (childCount > 0) {
            throw new BizException("该菜单下仍存在 " + childCount + " 个子节点或按钮权限，请先删除子节点");
        }
        Set<Long> affectedRoleIds = roleMenuMapper.selectList(
                        new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getMenuId, id))
                .stream().map(SysRoleMenu::getRoleId).collect(Collectors.toSet());

        menuMapper.deleteById(id);
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getMenuId, id));

        kickUsersOfRolesAfterCommit(affectedRoleIds, "系统菜单权限已被调整，请重新登录加载最新权限");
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

    /**
     * 校验非超管对目录/父菜单执行停用、改类型或移动层级时，其所有子孙节点的权限标识均在操作者自身权限集合内，
     * 防止通过停用/移动无 permCode 的父目录间接禁用高权子菜单或按钮。
     */
    private void assertDescendantPermsOwned(Long rootId, Set<String> myPerms) {
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getId, SysMenu::getParentId, SysMenu::getPermCode));
        Map<Long, List<SysMenu>> childrenMap = new HashMap<>();
        for (SysMenu m : all) {
            childrenMap.computeIfAbsent(m.getParentId(), k -> new ArrayList<>()).add(m);
        }
        Set<Long> visited = new HashSet<>();
        List<SysMenu> stack = new ArrayList<>();
        List<SysMenu> directKids = childrenMap.get(rootId);
        if (directKids != null) {
            stack.addAll(directKids);
        }
        while (!stack.isEmpty()) {
            SysMenu child = stack.remove(stack.size() - 1);
            if (!visited.add(child.getId())) {
                continue;
            }
            String perm = child.getPermCode();
            if (perm != null && !perm.isBlank() && !myPerms.contains(perm)) {
                throw new BizException("权限不足：该菜单下包含您未拥有的子权限节点 [" + perm + "]，禁止修改状态或调整层级");
            }
            List<SysMenu> nextKids = childrenMap.get(child.getId());
            if (nextKids != null) {
                stack.addAll(nextKids);
            }
        }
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

    private boolean isDescendant(Long ancestorId, Long candidateParentId) {
        if (candidateParentId == null || candidateParentId == 0L) {
            return false;
        }
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getId, SysMenu::getParentId));
        Map<Long, Long> parentMap = new HashMap<>();
        for (SysMenu m : all) {
            parentMap.put(m.getId(), m.getParentId());
        }
        Long cursor = candidateParentId;
        int guard = 0;
        while (cursor != null && cursor != 0L && guard++ < 32) {
            if (ancestorId.equals(cursor)) {
                return true;
            }
            cursor = parentMap.get(cursor);
        }
        return false;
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

    private void applyDtoToEntity(MenuSaveDTO dto, Long parentId, SysMenu entity) {
        entity.setParentId(parentId);
        entity.setMenuName(dto.getMenuName().trim());
        entity.setMenuType(dto.getMenuType());
        entity.setPermCode(StringUtils.trimToNull(dto.getPermCode()));
        entity.setRoutePath(dto.getMenuType() == 3 ? null : StringUtils.trimToNull(dto.getRoutePath()));
        entity.setComponentPath(dto.getMenuType() == 2 ? StringUtils.trimToNull(dto.getComponentPath()) : null);
        entity.setIconName(dto.getMenuType() == 3 ? null : StringUtils.trimToNull(dto.getIconName()));
        entity.setVisibleFlag(dto.getVisibleFlag() == null ? 1 : dto.getVisibleFlag());
        entity.setSortOrder(dto.getSortOrder() == null ? 1 : dto.getSortOrder());
        entity.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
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
