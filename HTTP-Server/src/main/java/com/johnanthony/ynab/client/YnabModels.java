package com.johnanthony.ynab.client;

/**
 * YnabModels — Placeholder for strongly typed API responses if we choose to evolve 
 * away from Map<String, Object>. Currently, YnabClient relies on Map<String, Object>
 * exactly like the Python source to easily pass unstructured JSON through to the LLM.
 */
public class YnabModels {
    // Left intentionally empty. 
    // Data is processed as unstructured Maps to preserve compatibility with 
    // the existing Python tools logic that iterates and filters dynamic fields.
}
