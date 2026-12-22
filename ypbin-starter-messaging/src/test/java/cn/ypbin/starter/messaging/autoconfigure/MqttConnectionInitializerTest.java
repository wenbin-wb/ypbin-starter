/*
 * Copyright (c) 2024-present ypbin-starter authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cn.ypbin.starter.messaging.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.ypbin.starter.messaging.mqtt.MqttProperties;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.junit.jupiter.api.Test;

/**
 * {@link MqttAutoConfiguration} 连接初始化与 timeToWait 测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class MqttConnectionInitializerTest {

    @Test
    void mqttClientShouldNotConnectUntilInitializer() throws Exception {
        MqttProperties properties = new MqttProperties();
        properties.setUrl("tcp://127.0.0.1:1883");
        properties.setTimeToWait(5);

        IMqttClient client = new MqttAutoConfiguration().mqttClient(properties);

        try {
            assertThat(client.isConnected()).isFalse();
            assertThat(((MqttClient) client).getTimeToWait()).isEqualTo(5_000L);
        } finally {
            client.close();
        }
    }

    @Test
    void connectFailureShouldCloseClientAndReleasePersistenceLock() throws Exception {
        IMqttClient client = mock(IMqttClient.class);
        when(client.isConnected()).thenReturn(false);
        MqttException failure = new MqttException(MqttException.REASON_CODE_SERVER_CONNECT_ERROR);
        doThrow(failure).when(client).connect(any(MqttConnectOptions.class));
        MqttProperties properties = new MqttProperties();

        assertThatThrownBy(() -> new MqttAutoConfiguration.MqttConnectionInitializer(client, properties).connect())
            .isInstanceOf(IllegalStateException.class)
            .hasCause(failure);

        verify(client).close();
    }
}
