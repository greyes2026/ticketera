package com.ticketera.eventos.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PublicationAmqpConfiguration {

    @Bean
    DirectExchange publicationExchange(@Value("${events.amqp.exchange}") String exchange) {
        return new DirectExchange(exchange, true, false);
    }

    @Bean
    DirectExchange publicationDeadLetterExchange(
            @Value("${events.amqp.dead-letter-exchange}") String exchange) {
        return new DirectExchange(exchange, true, false);
    }

    @Bean
    Queue initializationResultQueue(
            @Value("${events.amqp.initialization-result-queue}") String queue,
            @Value("${events.amqp.dead-letter-exchange}") String deadLetterExchange,
            @Value("${events.amqp.dead-letter-routing-key}") String deadLetterRoutingKey) {
        return QueueBuilder.durable(queue)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterRoutingKey)
                .build();
    }

    @Bean
    Binding initializationResultBinding(
            @Qualifier("initializationResultQueue") Queue initializationResultQueue,
            @Qualifier("publicationExchange") DirectExchange publicationExchange,
            @Value("${events.amqp.initialization-result-routing-key}") String routingKey) {
        return BindingBuilder.bind(initializationResultQueue)
                .to(publicationExchange)
                .with(routingKey);
    }

    @Bean
    Queue activationResultQueue(
            @Value("${events.amqp.activation-result-queue}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    Binding activationResultBinding(
            @Qualifier("activationResultQueue") Queue activationResultQueue,
            @Qualifier("publicationExchange") DirectExchange publicationExchange,
            @Value("${events.amqp.activation-result-routing-key}") String routingKey) {
        return BindingBuilder.bind(activationResultQueue)
                .to(publicationExchange)
                .with(routingKey);
    }

    @Bean
    Queue publicationDeadLetterQueue(
            @Value("${events.amqp.dead-letter-queue}") String queue) {
        return QueueBuilder.durable(queue).build();
    }

    @Bean
    Binding publicationDeadLetterBinding(
            @Qualifier("publicationDeadLetterQueue") Queue publicationDeadLetterQueue,
            @Qualifier("publicationDeadLetterExchange") DirectExchange publicationDeadLetterExchange,
            @Value("${events.amqp.dead-letter-routing-key}") String routingKey) {
        return BindingBuilder.bind(publicationDeadLetterQueue)
                .to(publicationDeadLetterExchange)
                .with(routingKey);
    }

    @Bean
    RabbitTemplate publicationRabbitTemplate(
            org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory) {
        RabbitTemplate rabbitTemplate = new RabbitTemplate(connectionFactory);
        rabbitTemplate.setMandatory(true);
        return rabbitTemplate;
    }
}
