package com.example.shop.model;

public sealed interface Shape {
  record Circle(double r) implements Shape {}

  record Square(double side) implements Shape {}

  record Rect(double w, double h) implements Shape {}
}
