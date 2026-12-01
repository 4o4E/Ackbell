"""Config flow exposing only existing Home Assistant script entities."""
from __future__ import annotations

import voluptuous as vol
from homeassistant import config_entries
from homeassistant.core import callback
from homeassistant.helpers import selector
from . import DOMAIN


class ChronosAlarmFlow(config_entries.ConfigFlow, domain=DOMAIN):
    VERSION = 1

    async def async_step_user(self, user_input=None):
        if self._async_current_entries():
            return self.async_abort(reason="single_instance_allowed")
        if user_input is not None:
            scripts = sorted(self.hass.states.async_entity_ids("script"))
            selected = user_input.get("allowed_scripts", [])
            if any(entity_id not in scripts for entity_id in selected):
                return self.async_show_form(step_id="user", data_schema=self._schema(scripts), errors={"base": "invalid_script"})
            return self.async_create_entry(title="Ackbell Alarm", data={"allowed_scripts": selected})
        return self.async_show_form(step_id="user", data_schema=self._schema(sorted(self.hass.states.async_entity_ids("script"))))

    @staticmethod
    def _schema(scripts):
        return vol.Schema({vol.Optional("allowed_scripts", default=[]): selector.EntitySelector(
            selector.EntitySelectorConfig(domain="script", multiple=True)
        )})
    @staticmethod
    @callback
    def async_get_options_flow(config_entry):
        return ChronosAlarmOptionsFlow()


class ChronosAlarmOptionsFlow(config_entries.OptionsFlow):
    async def async_step_init(self, user_input=None):
        scripts = sorted(self.hass.states.async_entity_ids("script"))
        if user_input is not None:
            selected = user_input.get("allowed_scripts", [])
            if any(entity_id not in scripts for entity_id in selected):
                return self.async_show_form(step_id="init", data_schema=self._schema(scripts), errors={"base": "invalid_script"})
            return self.async_create_entry(title="", data={"allowed_scripts": selected})
        current = self.config_entry.options.get("allowed_scripts", self.config_entry.data.get("allowed_scripts", []))
        return self.async_show_form(step_id="init", data_schema=self._schema(scripts, current))

    @staticmethod
    def _schema(scripts, default=None):
        return vol.Schema({vol.Optional("allowed_scripts", default=default or []): selector.EntitySelector(
            selector.EntitySelectorConfig(domain="script", multiple=True)
        )})
