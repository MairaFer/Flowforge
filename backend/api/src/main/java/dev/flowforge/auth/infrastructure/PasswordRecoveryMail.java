package dev.flowforge.auth.infrastructure;

import dev.flowforge.auth.application.PasswordRecoveryService.Requested;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class PasswordRecoveryMail {
    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordRecoveryMail.class);
    private final JavaMailSender mail;
    private final TaskExecutor delivery;
    private final String sender;

    PasswordRecoveryMail(JavaMailSender mail, @Qualifier("recoveryMailExecutor") TaskExecutor delivery,
                         @Value("${flowforge.mail-from}") String sender) {
        this.mail = mail;
        this.delivery = delivery;
        this.sender = sender;
    }

    @TransactionalEventListener
    void onRequest(Requested request) {
        try {
            delivery.execute(() -> send(request));
        } catch (TaskRejectedException exception) {
            LOGGER.warn("Password recovery delivery queue is full");
        }
    }

    private void send(Requested request) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(request.recipient());
        message.setSubject("FlowForge | Password recovery / Recuperação de senha");
        message.setText("""
            Use este código para redefinir sua senha. Ele expira em 30 minutos.
            Use this code to reset your password. It expires in 30 minutes.

            %s
            """.formatted(request.token()));
        try {
            mail.send(message);
        } catch (MailException exception) {
            LOGGER.warn("Password recovery SMTP delivery failed");
        }
    }
}

@Configuration
class PasswordRecoveryMailConfiguration {
    @Bean
    ThreadPoolTaskExecutor recoveryMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(32);
        executor.setThreadNamePrefix("password-recovery-");
        return executor;
    }
}
