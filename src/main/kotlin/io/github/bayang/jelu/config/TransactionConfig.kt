package io.github.bayang.jelu.config

import org.jetbrains.exposed.v1.spring7.transaction.ExposedSpringTransactionAttributeSource
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.support.AbstractBeanDefinition
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.function.Supplier

// Spring commits when a checked exception escapes @Transactional, and Exposed's EntityNotFoundException and the
// Jelu errors are all checked, so a failed request kept what it wrote first (fork issue 10). Exposed's starter puts
// its own @Primary attribute source in front of the interceptor, so @EnableTransactionManagement(rollbackOn) is ignored.
@Configuration
class TransactionConfig {
    companion object {
        // the definition is changed, not the bean: the bean is created too early for a BeanPostProcessor to see it
        @Bean
        @JvmStatic
        fun rollbackOnAllExceptions() =
            BeanFactoryPostProcessor { factory ->
                val definition = factory.getBeanDefinition("exposedSpringTransactionAttributeSource") as AbstractBeanDefinition
                definition.instanceSupplier =
                    Supplier { ExposedSpringTransactionAttributeSource(rollbackExceptions = listOf(Exception::class.java)) }
            }
    }
}
