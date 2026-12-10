package com.example.cloud

import android.content.Context
import com.example.BuildConfig
import java.util.concurrent.ConcurrentHashMap

data class CloudProviderDescriptor(
    val id: String,
    val displayName: String,
    val description: String,
    val authType: CloudAuthType,
    val debugOnly: Boolean = false,
    val create: (Context) -> CloudProvider
)

object CloudProviderRegistry {

    private val descriptors = ConcurrentHashMap<String, CloudProviderDescriptor>()

    init {
        registerDefaultProviders()
    }

    fun registerDefaultProviders() {
        register(WebDavCloudProvider.descriptor())
        register(S3CompatibleCloudProvider.descriptor())
        register(SftpCloudProvider.descriptor())
        register(FtpsCloudProvider.descriptor())
        register(FakeCloudProvider.descriptor())
    }

    fun register(descriptor: CloudProviderDescriptor) {
        descriptors[descriptor.id] = descriptor
    }

    fun unregister(providerId: String) {
        descriptors.remove(providerId)
    }

    fun clear() {
        descriptors.clear()
    }

    fun listProviders(includeDebugOnly: Boolean = BuildConfig.DEBUG): List<CloudProviderDescriptor> {
        return descriptors.values
            .filter { includeDebugOnly || !it.debugOnly }
            .sortedBy { it.displayName.lowercase() }
    }

    fun getDescriptor(
        providerId: String,
        includeDebugOnly: Boolean = BuildConfig.DEBUG
    ): CloudProviderDescriptor? {
        val descriptor = descriptors[providerId] ?: return null
        if (!includeDebugOnly && descriptor.debugOnly) return null
        return descriptor
    }

    fun createProvider(
        providerId: String,
        context: Context,
        includeDebugOnly: Boolean = BuildConfig.DEBUG
    ): CloudProvider? {
        val descriptor = getDescriptor(providerId, includeDebugOnly) ?: return null
        return descriptor.create(context.applicationContext)
    }
}
