package com.fynx.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxBackendClientProductionUrlTest {
    @Test
    fun rejectsTheNeonTestingHostRegardlessOfPathPortOrHostCase() {
        listOf(
            "https://br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech",
            "https://br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech/api",
            "https://BR-FLORAL-SHAPE-B5MBAJL5-FYNXAPI.COMPUTE.C-7.US-EAST-2.AWS.NEON.TECH:8443/v1"
        ).forEach { url ->
            assertTrue("$url must be rejected as a production endpoint", FynxBackendClient.isNeonTestingBackendUrl(url))
        }
    }

    @Test
    fun allowsDistinctHttpsProductionHosts() {
        listOf(
            "https://api.fynx.example",
            "https://fynx-production.example/api"
        ).forEach { url ->
            assertFalse("$url must not be classified as the Neon testing host", FynxBackendClient.isNeonTestingBackendUrl(url))
        }
    }

    @Test
    fun malformedUrlsAreNotMisclassifiedAsTheTestingHost() {
        assertFalse(FynxBackendClient.isNeonTestingBackendUrl("not a URL"))
    }
}
