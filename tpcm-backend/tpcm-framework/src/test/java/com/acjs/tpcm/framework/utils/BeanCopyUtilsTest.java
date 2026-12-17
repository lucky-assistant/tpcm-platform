package com.acjs.tpcm.framework.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link BeanCopyUtils} 单元测试
 */
class BeanCopyUtilsTest {

    public static class SourceBean {
        private Long id;
        private String name;

        public SourceBean(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        public Long getId() {
            return id;
        }

        public String getName() {
            return name;
        }
    }

    public static class TargetBean {
        private Long id;
        private String name;
        private String label;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }
    }

    @Test
    void shouldCopySingleBeanAndListWithCallback() {
        assertNull(BeanCopyUtils.copy(null, TargetBean::new));
        assertTrue(BeanCopyUtils.copyList(null, TargetBean::new).isEmpty());

        SourceBean src = new SourceBean(1L, "admin");
        TargetBean dst = BeanCopyUtils.copy(src, TargetBean::new, (s, t) -> t.setLabel("USER:" + s.getName()));
        assertEquals(1L, dst.getId());
        assertEquals("admin", dst.getName());
        assertEquals("USER:admin", dst.getLabel());

        List<TargetBean> copied = BeanCopyUtils.copyList(
                List.of(new SourceBean(1L, "a"), new SourceBean(2L, "b")), TargetBean::new);
        assertEquals(2, copied.size());
        assertEquals("b", copied.get(1).getName());
    }
}
