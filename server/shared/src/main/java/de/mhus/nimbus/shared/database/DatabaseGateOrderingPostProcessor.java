package de.mhus.nimbus.shared.database;

import de.mhus.nimbus.shared.schema.SchemaMigrationService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.stereotype.Component;

/**
 * Lets every Mongo repository depend on the identity guard and the schema
 * migration, so nothing is read before the database has been checked.
 */
@Component
@Slf4j
public class DatabaseGateOrderingPostProcessor implements BeanFactoryPostProcessor {

    private static final String MONGO_REPOSITORY_FACTORY_BEAN =
            "org.springframework.data.mongodb.repository.support.MongoRepositoryFactoryBean";

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> gates = Stream.of(DatabaseIdentityGuard.BEAN_NAME, SchemaMigrationService.BEAN_NAME)
                .filter(beanFactory::containsBeanDefinition)
                .toList();
        if (gates.isEmpty()) {
            return;
        }
        int wired = 0;
        for (String name : beanFactory.getBeanDefinitionNames()) {
            BeanDefinition definition = beanFactory.getBeanDefinition(name);
            if (!MONGO_REPOSITORY_FACTORY_BEAN.equals(definition.getBeanClassName())) {
                continue;
            }
            Set<String> dependsOn = new LinkedHashSet<>();
            if (definition.getDependsOn() != null) {
                dependsOn.addAll(List.of(definition.getDependsOn()));
            }
            dependsOn.addAll(gates);
            definition.setDependsOn(dependsOn.toArray(String[]::new));
            wired++;
        }
        if (wired == 0) {
            log.warn("No Mongo repository found to order after {}", gates);
        }
    }
}
