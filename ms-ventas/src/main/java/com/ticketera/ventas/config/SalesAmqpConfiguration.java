package com.ticketera.ventas.config;

import org.springframework.amqp.core.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

@Configuration
public class SalesAmqpConfiguration {

    @Value("${ventas.amqp.exchange:ticketera.publication}")
    private String exchange;

    @Value("${ventas.amqp.initialization-command-queue:sales.inventory.initialize}")
    private String initializationCommandQueue;

    @Value("${ventas.amqp.initialization-command-routing-key:inventory.initialize}")
    private String initializationCommandRoutingKey;

    @Value("${ventas.amqp.initialization-result-routing-key:inventory.initialization.result}")
    private String initializationResultRoutingKey;

    @Value("${ventas.amqp.event-published-queue:sales.event.published}")
    private String eventPublishedQueue;

    @Value("${ventas.amqp.event-published-routing-key:event.published}")
    private String eventPublishedRoutingKey;

    @Value("${ventas.amqp.dead-letter-exchange:dlx.mvp.events}")
    private String deadLetterExchange;

    @Value("${ventas.amqp.dead-letter-routing-key:events.dlq}")
    private String deadLetterRoutingKey;

    @Bean
    public DirectExchange publicationExchange() {
        return new DirectExchange(exchange, true, false);
    }

    @Bean
    public Queue initializationCommandQueue() {
        return QueueBuilder.durable(initializationCommandQueue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterRoutingKey)
                .build();
    }

    @Bean
    public Binding initializationCommandBinding(
            @Qualifier("initializationCommandQueue") Queue initializationCommandQueue,
            DirectExchange publicationExchange) {
        return BindingBuilder.bind(initializationCommandQueue)
                .to(publicationExchange)
                .with(initializationCommandRoutingKey);
    }

    @Bean
    public Queue eventPublishedQueue() {
        return QueueBuilder.durable(eventPublishedQueue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterRoutingKey)
                .build();
    }

    @Bean
    public Binding eventPublishedBinding(
            @Qualifier("eventPublishedQueue") Queue eventPublishedQueue,
            DirectExchange publicationExchange) {
        return BindingBuilder.bind(eventPublishedQueue)
                .to(publicationExchange)
                .with(eventPublishedRoutingKey);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        return template;
    }
}
