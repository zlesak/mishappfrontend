package cz.uhk.zlesak.threejslearningapp.backend.persistence;

import org.springframework.boot.persistence.autoconfigure.EntityScanner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.annotation.TypeAlias;
import org.springframework.data.mongodb.MongoManagedTypes;
import org.springframework.data.mongodb.core.mapping.Document;

/** Tells Spring Data which stored classes to know from the start. */
@Configuration(proxyBeanMethods = false)
class MongoTypesConfig {

    /**
     * Replaces Spring Boot's default, which finds only {@link Document} classes. A class stored
     * inside a document under a {@link TypeAlias}, such as a quiz question, would then become known
     * on its first write. Reading its alias before that fails, and keeps failing until the next
     * restart because the type mapper remembers that the alias meant nothing.
     *
     * <p>Indexes are still created for {@link Document} classes only.
     */
    @Bean
    static MongoManagedTypes mongoManagedTypes(ApplicationContext context) throws ClassNotFoundException {
        return MongoManagedTypes.fromIterable(new EntityScanner(context).scan(Document.class, TypeAlias.class));
    }
}
