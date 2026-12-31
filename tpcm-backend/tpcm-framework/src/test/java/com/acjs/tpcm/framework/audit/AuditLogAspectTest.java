package com.acjs.tpcm.framework.audit;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.lang.annotation.Annotation;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditLogAspectTest {

    @Test
    void capturesAuditContextSummaryClearsThreadLocalMasksSecretsAndHandlesBinaryData() throws Throwable {
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        AuditLogAspect aspect = new AuditLogAspect(publisher);

        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.getName()).thenReturn("deleteSample");
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.getArgs()).thenReturn(new Object[]{
                Map.of("id", "930001", "privateKey", "SECRET_KEY_VALUE", "appSecret", "APP_SEC"),
                new byte[]{1, 2, 3, 4}
        });
        when(pjp.proceed()).thenAnswer(inv -> {
            AuditContext.setSummary("删除自定义角色「测试角色」（ID=930001）");
            return null;
        });

        AuditLog auditLog = new AuditLog() {
            @Override
            public Class<? extends Annotation> annotationType() { return AuditLog.class; }
            @Override
            public String module() { return "角色管理"; }
            @Override
            public String action() { return "DELETE"; }
        };

        aspect.aroundAudit(pjp, auditLog);

        // finally 必须清理 AuditContext，防止线程池复用串数据
        assertNull(AuditContext.getSummary());

        ArgumentCaptor<OperAuditEvent> cap = ArgumentCaptor.forClass(OperAuditEvent.class);
        verify(publisher, times(1)).publishEvent(cap.capture());
        String params = cap.getValue().maskedRequestParam();
        assertTrue(params.contains("operationSummary"));
        assertTrue(params.contains("删除自定义角色「测试角色」（ID=930001）"));
        assertTrue(params.contains("[BinaryData:size=4]"));
        assertFalse(params.contains("SECRET_KEY_VALUE"));
        assertFalse(params.contains("APP_SEC"));
        assertTrue(params.contains("******"));
    }
}
